pluginManagement {
    repositories {
        google {
            content {
                includeGroupByRegex("com[.]android.*")
                includeGroupByRegex("com[.]google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "Ashes"

// Pure Kotlin/JVM: no Android dependency, fully unit-testable on the desktop.
include(":algorithms")
include(":core-engine")

// `./gradlew -PjvmOnly …` skips the Android modules, so the engine and its tests build on a
// machine with no Android SDK. (The Android Gradle plugin is still resolved, because the root
// build declares it.)
if (!providers.gradleProperty("jvmOnly").isPresent) {
    // Android: the engine's storage port, volume discovery, sensors.
    include(":platform-android")
    // The application.
    include(":app")
}
