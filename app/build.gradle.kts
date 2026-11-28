plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

// One signing key for every build type, kept outside git (keystore/ is ignored) so that rebuilding on another
// checkout of this directory can update an installed app without uninstalling it (which would drop its data).
val keystoreFile = rootProject.file("keystore/m2fp.keystore")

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
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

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
                // The screenshot renderer is a tool, and Robolectric takes about 10 s to start.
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

    testImplementation("junit:junit:4.13.2")
    // Robolectric renders the screenshots (ScreenshotTest); the tests proper do not use it.
    testImplementation("org.robolectric:robolectric:4.18.1")
    testImplementation("androidx.compose.ui:ui-test-junit4")

    // Database and backup tests, run inside the app on the emulator.
    androidTestImplementation("androidx.test:runner:1.7.0")
    androidTestImplementation("androidx.test.ext:junit:1.3.0")
}
