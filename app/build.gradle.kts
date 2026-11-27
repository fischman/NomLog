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
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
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
            all { it.maxHeapSize = "3g" }
        }
    }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2026.11.01"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.health.connect:connect-client:1.1.0")
    // Barcode decoding, on the device; the camera code is the app's own (ui/ScanScreen.kt).
    implementation("com.google.zxing:core:3.5.3")

    testImplementation("junit:junit:4.13.2")
    // Robolectric runs the database and UI tests on the JVM; there is no emulator in the build environment.
    testImplementation("org.robolectric:robolectric:4.18.1")
    testImplementation("androidx.compose.ui:ui-test-junit4")
}
