import org.jetbrains.kotlin.gradle.dsl.JvmTarget

// Pure Kotlin/JVM. The sanitisation standards as data: pass tables, verification policy, notes.
// No android.* imports — enforced by NoAndroidImportsTest in :core-engine, which scans this module too.
plugins {
    alias(libs.plugins.kotlin.jvm)
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    testImplementation(kotlin("test"))
    testImplementation(libs.junit)
}
