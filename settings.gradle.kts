pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
    // -Pr8shim=<path to fastr8-shim.jar> runs the R8 step in a native process instead of the Gradle daemon. The jar
    // has a class named like AGP's R8Tool, and classes on this build script classpath are found before AGP's.
    val r8shim = providers.gradleProperty("r8shim").orNull
    if (r8shim != null) {
        buildscript {
            dependencies { classpath(files(r8shim)) }
        }
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}
rootProject.name = "nomlog"
include(":app", ":uitest")
