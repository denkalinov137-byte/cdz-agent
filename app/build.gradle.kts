plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "ru.bench.cdz"
    compileSdk = 35

    defaultConfig {
        applicationId = "ru.bench.cdz"
        minSdk = 30
        targetSdk = 35
        versionCode = 19
        versionName = "3.1-full-deanon"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }
}

dependencies {
    implementation("androidx.core:core:1.13.1")
    // offline OCR for tests rendered as images
    implementation("com.google.mlkit:text-recognition:16.0.0")
}
