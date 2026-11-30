plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jlleitschuh.gradle.ktlint")
}

// One signing key for every build type, kept outside git (keystore/ is ignored) so that rebuilding on another
// checkout of this directory can update an installed app without uninstalling it (which would drop its data).
val keystoreFile = rootProject.file("keystore/m2fp.keystore")

/**
 * Puts the food database the app ships, built by tools/fooddb (see its README), into an asset directory of its
 * own: tools/fooddb/out holds other large files too.
 */
abstract class CopyFoodDb : DefaultTask() {
    @get:InputFiles abstract val db: ConfigurableFileCollection

    @get:OutputDirectory abstract val out: DirectoryProperty

    @TaskAction
    fun copy() {
        val f = db.singleFile
        check(f.isFile) { "No food database at $f: build it (tools/fooddb/README.md)" }
        f.copyTo(out.get().file(f.name).asFile, overwrite = true)
    }
}
val copyFoodDb = tasks.register<CopyFoodDb>("copyFoodDb") { db.from(rootProject.file("tools/fooddb/out/foods.sqlite")) }

android {
    namespace = "org.fischman.m2fp"
    compileSdk {
        version = release(37) { minorApiLevel = 1 }
    }

    defaultConfig {
        applicationId = "org.fischman.m2fp"
        minSdk = 37
        targetSdk = 37
        versionCode = 1
        versionName = "0.1"
        testInstrumentationRunner = "org.fischman.m2fp.EmulatorRunner"
        // Phones and the emulator. Each ABI adds about 1.2 MB of native SQLite.
        ndk { abiFilters += listOf("arm64-v8a", "x86_64") }
    }

    ndkVersion = "30.0.16248370"
    externalNativeBuild { ndkBuild { path = file("src/main/jni/Android.mk") } }

    // The food database ships as an asset (see CopyFoodDb), uncompressed so that FoodDb can read it in place.
    androidResources { noCompress += "sqlite" }

    signingConfigs {
        getByName("debug") {
            storeFile = keystoreFile
            storePassword = "android"
            keyAlias = "m2fp"
            keyPassword = "android"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
        // Release code signed with the local key; what .headless/build-and-deploy.sh --release builds.
        create("debugRelease") {
            initWith(getByName("release"))
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += "release"
        }
    }

    buildFeatures {
        compose = true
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
    sourceSets["androidTest"].assets.srcDir("src/test/resources")
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2026.11.01"))
    implementation("androidx.compose.material3:material3")
    // The calendar icon.
    implementation("androidx.compose.material:material-icons-core:1.7.8")
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.health.connect:connect-client:1.1.0")
    // Barcode scanning. The scan screen runs inside Google Play services, so the app has no camera code and needs
    // no camera permission.
    implementation("com.google.android.gms:play-services-code-scanner:16.1.0")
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

androidComponents {
    onVariants { it.sources.assets?.addGeneratedSourceDirectory(copyFoodDb, CopyFoodDb::out) }
}
