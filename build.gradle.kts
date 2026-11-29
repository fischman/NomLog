plugins {
    id("com.android.application") version "9.5.3" apply false
    id("com.android.test") version "9.5.3" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.4.21" apply false
    // Kotlin formatting and lint; .headless/build-and-deploy.sh runs ktlintFormat and ktlintCheck before building.
    id("org.jlleitschuh.gradle.ktlint") version "14.2.0" apply false
}
