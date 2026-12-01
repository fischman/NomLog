plugins {
    id("com.android.test")
    id("org.jlleitschuh.gradle.ktlint")
}

// Black-box end-to-end tests for :app. The test APK is its own app ("self-instrumenting"): it drives NomLog only
// through its UI, so it can test minified builds, and it writes Health Connect records as another app would.
android {
    namespace = "org.fischman.nomlog.uitest"
    compileSdk {
        version = release(37) { minorApiLevel = 1 }
    }
    targetProjectPath = ":app"
    experimentalProperties["android.experimental.self-instrumenting"] = true

    defaultConfig {
        minSdk = 37
        targetSdk = 37
        testInstrumentationRunner = "org.fischman.nomlog.uitest.EmulatorRunner"
    }

    signingConfigs {
        getByName("debug") {
            storeFile = rootProject.file("keystore/nomlog.keystore")
            storePassword = "android"
            keyAlias = "nomlog"
            keyPassword = "android"
        }
    }

    buildTypes {
        // Matches :app's debugRelease (minified, locally signed), so release code can be tested too.
        create("debugRelease") {
            signingConfig = signingConfigs.getByName("debug")
        }
    }
}

dependencies {
    implementation("androidx.test:runner:1.7.0")
    implementation("androidx.test.ext:junit:1.3.0")
    implementation("androidx.test.uiautomator:uiautomator:2.4.1")
    implementation("androidx.health.connect:connect-client:1.1.0")
}
