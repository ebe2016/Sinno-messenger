/*
 * File: app/build.gradle.kts
 * Purpose: Build settings for the SINNO MESSENGER Android app.
 * What it does: Sets the package id, Android versions (min 8.0), version name (A017 … A999, then B001 … Z999; versionCode = letter index * 999 + number), and signs
 *               every build with the fixed key in app/debug.keystore so new versions install
 *               over old ones without uninstalling. A031: androidx.browser (Google sign-in
 *               Custom Tab), androidx.security-crypto (encrypted sign-in session) and
 *               androidx.core (FileProvider for sharing the backup file). The Supabase
 *               URL and public (anon) key come from gradle.properties into BuildConfig.
 * Created: 2026-12-05
 */
plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "tz.sinnovate.messenger"
    compileSdk = 35

    defaultConfig {
        applicationId = "tz.sinnovate.messenger"
        minSdk = 26
        targetSdk = 34
        versionCode = 74
        versionName = "A074"
        // A031: Supabase project for sign-up. The anon/publishable key is public by design
        // (Row Level Security protects the data); it is kept in gradle.properties.
        buildConfigField("String", "SUPABASE_URL", "\"" + (project.findProperty("sinno.supabaseUrl") ?: "") + "\"")
        buildConfigField("String", "SUPABASE_ANON_KEY", "\"" + (project.findProperty("sinno.supabaseAnonKey") ?: "") + "\"")
    }

    buildFeatures {
        buildConfig = true
    }

    signingConfigs {
        getByName("debug") {
            storeFile = file("debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }

    buildTypes {
        getByName("debug") {
            signingConfig = signingConfigs.getByName("debug")
        }
        getByName("release") {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    implementation("androidx.core:core:1.13.1")
    implementation("androidx.browser:browser:1.8.0")
    implementation("androidx.security:security-crypto:1.0.0")
    // A060: hourly reply review and the daily report (runs late when offline = catches up)
    implementation("androidx.work:work-runtime:2.9.1")
    // A074: handwriting to text on the phone (Suggest a feature); the language model downloads once
    implementation("com.google.mlkit:digital-ink-recognition:18.1.0")
}
