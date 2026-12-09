plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

// The app's version is the workspace's, in Cargo.toml, as the desktop's is. Each release
// raises it, and the version code with it: 1.2.3 is 10203.
val appVersion = Regex("""\[workspace\.package][^\[]*?\nversion = "(\d+)\.(\d+)\.(\d+)"""")
    .find(rootDir.resolve("../Cargo.toml").readText())
    ?.destructured
    ?: error("No version in the workspace's Cargo.toml")

// The release key, from outside the repo: a keystore file and its passwords in these
// variables, as CI's secrets give them. Without them a release is signed with the debug
// key, to try on a phone, and is Skvaller Dev, a separate app beside the one signed with
// the release key: Android installs only one signature under an app ID.
val releaseKey = System.getenv("SKVALLER_KEYSTORE")?.let { file(it) }

android {
    namespace = "io.github.skvallerapp.skvaller"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }

    defaultConfig {
        applicationId = "io.github.skvallerapp.skvaller"
        minSdk = 26
        targetSdk = 37
        val (major, minor, patch) = appVersion
        versionCode = major.toInt() * 10000 + minor.toInt() * 100 + patch.toInt()
        versionName = "$major.$minor.$patch"
        // The Rust library is built for arm64 only (scripts/android-build.sh).
        ndk { abiFilters += "arm64-v8a" }
        manifestPlaceholders["appLabel"] = "Skvaller"
    }

    signingConfigs {
        if (releaseKey != null) {
            create("release") {
                storeFile = releaseKey
                storePassword = System.getenv("SKVALLER_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("SKVALLER_KEY_ALIAS")
                keyPassword = System.getenv("SKVALLER_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".dev"
            manifestPlaceholders["appLabel"] = "Skvaller Dev"
        }
        release {
            if (releaseKey != null) {
                signingConfig = signingConfigs.getByName("release")
            } else {
                signingConfig = signingConfigs.getByName("debug")
                applicationIdSuffix = ".dev"
                manifestPlaceholders["appLabel"] = "Skvaller Dev"
            }
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2026.12.00"))
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.navigation3:navigation3-ui:1.2.2")
    // Each screen on the back stack keeps its state while another covers it.
    implementation("androidx.lifecycle:lifecycle-viewmodel-navigation3:2.11.1")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.11.1")
    // On a wide screen, the account, the list and the article side by side.
    implementation("androidx.compose.material3.adaptive:adaptive-navigation3:1.3.0")
    // Links open in a Custom Tab, over the app.
    implementation("androidx.browser:browser:1.10.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
    // Syncs in the background while the app isn't open.
    implementation("androidx.work:work-runtime:2.12.0")
    // UniFFI's Kotlin bindings call the Rust library through JNA.
    implementation("net.java.dev.jna:jna:5.19.1@aar")
    // Must be the version of rustls-platform-verifier-android in Cargo.lock.
    implementation("org.rustls:rustls-platform-verifier:0.2.0")
}
