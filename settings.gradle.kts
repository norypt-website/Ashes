// Google's Maven repository answers 404 to every request from some networks (certain VPN and
// datacenter exits). Setting ASHES_GOOGLE_MIRROR to a mirror URL substitutes it for the Google
// artifact groups only. Off by default: the mirror is a convenience, google() is the source of truth.
pluginManagement {
    repositories {
        val mirror = System.getenv("ASHES_GOOGLE_MIRROR")?.takeIf { it.isNotBlank() }
        if (mirror != null) {
            maven(mirror) {
                content {
                    includeGroupByRegex("com[.]android.*")
                    includeGroupByRegex("com[.]google.*")
                    includeGroupByRegex("androidx.*")
                }
            }
        } else {
            google {
                content {
                    includeGroupByRegex("com[.]android.*")
                    includeGroupByRegex("com[.]google.*")
                    includeGroupByRegex("androidx.*")
                }
            }
        }
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        val mirror = System.getenv("ASHES_GOOGLE_MIRROR")?.takeIf { it.isNotBlank() }
        if (mirror != null) {
            maven(mirror) {
                content {
                    includeGroupByRegex("com[.]android.*")
                    includeGroupByRegex("com[.]google.*")
                    includeGroupByRegex("androidx.*")
                }
            }
        } else {
            google()
        }
        mavenCentral()
    }
}

rootProject.name = "Ashes"

// Pure Kotlin/JVM: no Android dependency, fully unit-testable on the desktop.
include(":algorithms")
include(":core-engine")

// `./gradlew -PjvmOnly …` skips the Android modules, so the engine and its tests build on a
// machine with no Android SDK. (The Android Gradle plugin is still resolved, because the root
// build declares it; use ASHES_GOOGLE_MIRROR when Google's repository is unreachable.)
if (!providers.gradleProperty("jvmOnly").isPresent) {
    // Android: the engine's storage port, volume discovery, sensors.
    include(":platform-android")
    // The application.
    include(":app")
}
