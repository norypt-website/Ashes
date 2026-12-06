import org.jetbrains.kotlin.gradle.dsl.JvmTarget

// Everything that touches Android: the engine's storage port over android.system.Os,
// volume discovery, battery and thermal readings, and a tiny native helper (src/main/cpp) for
// the one storage call android.system.Os does not expose: posix_fadvise. No UI.
plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "com.norypt.ashes.platform"
    compileSdk {
        version = release(37) { minorApiLevel = 1 }
    }
    buildToolsVersion = "37.0.0"
    // Pinned so every build, local or CI, compiles the native helper with the same toolchain.
    ndkVersion = "27.3.13750724"

    defaultConfig {
        minSdk = 26
        consumerProguardFiles("consumer-rules.pro")
        externalNativeBuild {
            cmake {
                // 16 KB page alignment, needed on devices with 16 KB pages (the NDK default
                // from r28, explicit here for r27).
                arguments += listOf("-DANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON")
            }
        }
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    lint {
        abortOnError = false
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    api(project(":core-engine"))
    implementation(libs.androidx.core.ktx)
    implementation(libs.kotlinx.coroutines.android)
}
