// Root build file. Plugin versions live in gradle/libs.versions.toml.
//
// Every plugin is declared here with `apply false` so all modules share one plugin classloader.
// The Android Gradle plugin (9.x) compiles Kotlin itself, using the Kotlin Gradle plugin found on
// this shared classpath. Declaring kotlin-jvm here is what pins that Kotlin version for the
// Android modules too, so the pure JVM modules, the Android modules and the Compose compiler
// plugin always use one and the same Kotlin release.
plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.kotlin.compose) apply false
}
