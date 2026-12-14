import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.library)
}

// CI sets this so a build without WebRTC AEC3 fails instead of silently shipping without it.
val requireAec3 = providers.gradleProperty("auravox.requireAec3").map(String::toBoolean).orElse(false)

android {
    namespace = "com.auravox.live.engine"
    compileSdk = libs.versions.androidCompileSdk.get().toInt()
    ndkVersion = libs.versions.ndk.get()

    defaultConfig {
        minSdk = libs.versions.androidMinSdk.get().toInt()
        consumerProguardFiles("consumer-rules.pro")

        externalNativeBuild {
            cmake {
                arguments += listOf("-DANDROID_STL=c++_shared", "-DAV_REQUIRE_AEC3=${if (requireAec3.get()) "ON" else "OFF"}")
            }
        }
        ndk {
            // Phones (arm64) plus emulators and ChromeOS (x86_64); WebRTC APM is prebuilt per ABI.
            abiFilters += listOf("arm64-v8a", "x86_64")
        }
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = libs.versions.cmake.get()
        }
    }

    buildFeatures {
        prefab = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    lint {
        abortOnError = true
        warningsAsErrors = false
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    implementation(libs.oboe)
    testImplementation(libs.junit)
}
