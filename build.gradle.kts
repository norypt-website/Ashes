// Root build file. Plugin versions live in gradle/libs.versions.toml.
//
// Every plugin is declared here with `apply false` so all modules share one plugin classloader.
// The Kotlin Android plugin links against Android Gradle plugin classes, so the two must be
// loaded together: declaring one at the root and the other in a module fails with
// "com/android/build/gradle/api/BaseVariant" the moment the Kotlin plugin is applied.
plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.kotlin.android) apply false
    alias(libs.plugins.kotlin.compose) apply false
}
