plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jlleitschuh.gradle.ktlint")
}

// One signing key for all build types, git-ignored for privacy and security. Copy it by hand to any other checkout
// to let its builds update an installed app.
val keystoreFile = rootProject.file("keystore/nomlog.keystore")

// The food database the app ships, which fooddb/build.py writes into a directory of its own.
val foodDbAssets = rootProject.file("fooddb/out/apk")
tasks.named("preBuild") {
    val db = foodDbAssets.resolve("foods.zdb")
    doFirst { check(db.isFile) { "No food database at $db: build it (fooddb/README.md)" } }
}

// The commit the app is built from, for the About screen: HEAD's short hash, plus "-dirty" when the checkout has any
// change git sees (untracked files too; `git describe --dirty` misses those). "unknown" outside a git checkout.
// The dirty check answers with its exit value and prints nothing: Gradle's configuration cache, when enabled, is
// reused only while the output of such commands stays the same, and the list of changed files changes with any edit.
fun git(vararg args: String) = providers.exec {
    commandLine("git", *args)
    isIgnoreExitValue = true
}.standardOutput.asText.get().trim()
val dirty = providers.exec {
    commandLine("bash", "-c", "[ -z \"\$(git status --porcelain)\" ]")
    isIgnoreExitValue = true
}.result.get().exitValue != 0
val gitCommit = git("rev-parse", "--short", "HEAD").ifEmpty { "unknown" } + if (dirty) "-dirty" else ""
// A Play build must name the commit it was built from: stop rather than ship "unknown" (git missing, or too old for
// the repository: relative worktrees need git 2.48) or "-dirty".
tasks.matching { it.name == "preReleaseBuild" }.configureEach {
    val commit = gitCommit
    doFirst {
        check(commit != "unknown" && !commit.endsWith("-dirty")) {
            "Release build from commit \"$commit\": build from a clean checkout that `git rev-parse HEAD` can read"
        }
    }
}

android {
    namespace = "org.fischman.nomlog"
    compileSdk {
        version = release(37) { minorApiLevel = 1 }
    }

    defaultConfig {
        applicationId = "org.fischman.nomlog"
        minSdk = 37
        targetSdk = 37
        // The next Play release: bumped right after each one is uploaded and tagged Play/1.<release - 1>, so that the
        // next upload has a new versionCode. The version name follows it (versionCode 1 was 1.0, 2 is 1.1).
        val release = 6
        versionCode = release
        versionName = "1.${release - 1} ($gitCommit)"
        testInstrumentationRunner = "org.fischman.nomlog.EmulatorRunner"
        // Phones and the emulator. Each ABI adds about 1.2 MB of native SQLite.
        ndk { abiFilters += listOf("arm64-v8a", "x86_64") }
    }

    ndkVersion = "30.0.16248370"
    externalNativeBuild { ndkBuild { path = file("src/main/jni/Android.mk") } }

    // The food database ships as an asset of zstd chunks, stored as is so that FoodDb can read it in place.
    sourceSets["main"].assets.directories += foodDbAssets.path
    androidResources { noCompress += "zdb" }

    signingConfigs {
        getByName("debug") {
            storeFile = keystoreFile
            storePassword = "android"
            keyAlias = "nomlog"
            keyPassword = "android"
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".local"
        }
        release {
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
        // Release code signed with the local key; what .headless/build-and-deploy.sh --release builds.
        create("debugRelease") {
            initWith(getByName("release"))
            signingConfig = signingConfigs.getByName("debug")
            applicationIdSuffix = ".local"
            matchingFallbacks += "release"
        }
    }

    // The locally built types are a separate app, "NomLog LOCAL" with a red icon, so they can be installed next to
    // the one from the Play Store (release, built by build-and-deploy.sh --release-aab) without touching its data.
    sourceSets["debug"].res.directories += "src/local/res"
    sourceSets["debugRelease"].res.directories += "src/local/res"

    buildFeatures {
        compose = true
        // For BuildConfig.APPLICATION_ID (Backup).
        buildConfig = true
    }

    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            all {
                it.maxHeapSize = "3g"
                // Only the quick JIT: the screenshot renderer is mostly startup, and this takes about 1.5 s off its 15 s.
                it.jvmArgs("-XX:TieredStopAtLevel=1")
                // The screenshot renderer is a tool, and takes about 6 s to start: Robolectric about 3 s, the first
                // Compose screen about 3 s more.
                if (!project.hasProperty("screenshots")) it.exclude("**/ScreenshotTest*")
            }
        }
    }

    // The device tests read the same food database fixture as the screenshot renderer.
    sourceSets["androidTest"].assets.directories += "src/test/resources"
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2026.11.01"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.health.connect:connect-client:1.1.0")
    // Barcode scanning. The scan screen runs inside Google Play services, so the app has no camera code and needs
    // no camera permission.
    implementation("com.google.android.gms:play-services-code-scanner:16.1.0")
    // The scanner's play-services-base asks for fragment 1.0.0, which Play Console reports as outdated.
    implementation("androidx.fragment:fragment:1.9.1")
    // SQLite with a VFS of the app's own, to read the food database inside the APK (FoodDb).
    implementation("androidx.sqlite:sqlite-bundled:2.7.1")

    testImplementation("junit:junit:4.13.2")
    // Robolectric renders the screenshots (ScreenshotTest); the tests proper do not use it.
    testImplementation("org.robolectric:robolectric:4.18.1")
    testImplementation("androidx.compose.ui:ui-test-junit4")
    // Robolectric cannot load the bundled SQLite's Android library, and its own SQLite has no FTS5: the unit tests
    // use the same SQLite built for the desktop JVM.
    testImplementation("androidx.sqlite:sqlite-bundled-jvm:2.7.1")

    // Database and backup tests, run inside the app on the emulator.
    androidTestImplementation("androidx.test:runner:1.7.0")
    androidTestImplementation("androidx.test.ext:junit:1.3.0")
}

configurations.matching { it.name.endsWith("UnitTestRuntimeClasspath") }.configureEach {
    exclude(group = "androidx.sqlite", module = "sqlite-bundled-android")
}
