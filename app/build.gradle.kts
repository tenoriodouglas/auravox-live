import java.util.Properties
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.compose)
    alias(libs.plugins.kotlin.serialization)
}

// Secrets come from local.properties (dev) or environment variables (CI); never committed.
val localProperties = Properties().apply {
    rootProject.file("local.properties").takeIf { it.exists() }?.inputStream()?.use(::load)
}

fun secret(name: String): String? = localProperties.getProperty(name) ?: providers.environmentVariable(name).orNull

// Registered in the Spotify developer dashboard together with the package names and the SHA-1 of debug.keystore.
val spotifyClientId = "1e6d47dd3cef48e1a453c97d99419e5c"
val spotifyRedirectUri = "auravox-live://spotify-callback"

// Release signing is enabled only when a keystore is provided (CI deploy job or local.properties).
val releaseKeystore = secret("KEYSTORE_FILE")?.let(::file)?.takeIf { it.exists() }

android {
    namespace = "com.auravox.live"
    compileSdk = libs.versions.androidCompileSdk.get().toInt()
    ndkVersion = libs.versions.ndk.get() // strips the native libraries when packaging

    defaultConfig {
        applicationId = "com.auravox.live"
        minSdk = libs.versions.androidMinSdk.get().toInt()
        targetSdk = libs.versions.androidTargetSdk.get().toInt()
        // CI sets VERSION_CODE = run number, so every build is unique and increasing.
        versionCode = secret("VERSION_CODE")?.toIntOrNull() ?: 1
        versionName = "0.1.0"
        // x86_64 covers emulators and ChromeOS.
        ndk { abiFilters += listOf("arm64-v8a", "x86_64") }
        // Public identifier of the Spotify developer app (not a secret); overridable for forks.
        buildConfigField("String", "SPOTIFY_CLIENT_ID", "\"${secret("SPOTIFY_CLIENT_ID") ?: spotifyClientId}\"")
        buildConfigField("String", "SPOTIFY_REDIRECT_URI", "\"$spotifyRedirectUri\"")
    }

    signingConfigs {
        // Fixed debug key (committed on purpose): CI runners would otherwise generate a new one per
        // build and Android refuses to update an app signed with a different key. Grants nothing in production.
        getByName("debug") {
            storeFile = file("debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
        if (releaseKeystore != null) {
            create("release") {
                storeFile = releaseKeystore
                storePassword = secret("KEYSTORE_PASSWORD")
                keyAlias = secret("KEY_ALIAS")
                keyPassword = secret("KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        debug {
            // Installs side by side with the store build.
            applicationIdSuffix = ".debug"
            signingConfig = signingConfigs.getByName("debug")
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release")
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true // updater version code and Spotify ids
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    lint {
        abortOnError = true
        warningsAsErrors = false
        checkDependencies = true
    }

    packaging {
        resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    implementation(project(":engine"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    // Spotify App Remote is only distributed as an AAR (github.com/spotify/android-sdk); it maps JSON with Gson.
    implementation(files("libs/spotify-app-remote-release-0.8.0.aar"))
    implementation(libs.gson)
    // Authorizes App Remote up front; its own consent screen can stall when Spotify is in the background.
    implementation(libs.spotify.auth)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.iconsExtended)
    debugImplementation(libs.androidx.compose.ui.tooling)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
}
