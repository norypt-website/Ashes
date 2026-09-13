import org.jetbrains.kotlin.gradle.dsl.JvmTarget

// The wipe engine: fill, crumbs, name scrub, in-place passes, verification, release, recovery.
// Pure Kotlin/JVM. It reaches storage only through FileSystemPort, so every phase — including
// ENOSPC, cancellation and process death at any point — is exercised by JVM tests against an
// in-memory block filesystem. NoAndroidImportsTest fails the build if android.* ever leaks in.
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
    api(project(":algorithms"))

    testImplementation(kotlin("test"))
    testImplementation(libs.junit)
}

tasks.test {
    // NoAndroidImportsTest reads these source trees from disk. Declared as inputs so the task
    // re-runs when they change instead of reporting a stale green.
    inputs.dir(layout.projectDirectory.dir("src/main/kotlin"))
    inputs.dir(rootProject.layout.projectDirectory.dir("algorithms/src/main/kotlin"))
    maxHeapSize = "1g"
}
