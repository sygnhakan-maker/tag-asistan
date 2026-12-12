plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.hakan.tagasistan"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.hakan.tagasistan"
        minSdk = 26
        targetSdk = 34
        versionCode = 17
        versionName = "0.6.5"
    }

    signingConfigs {
        create("sabit") {
            storeFile = file("tagasistan.keystore")
            storePassword = "tagasistan"
            keyAlias = "tagasistan"
            keyPassword = "tagasistan"
        }
    }

    buildTypes {
        getByName("debug") {
            signingConfig = signingConfigs.getByName("sabit")
        }
        getByName("release") {
            isMinifyEnabled = false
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
    // Ekrandan yazı tanıma (telefonda, internetsiz) — Martı mesajı yazı olarak okunamazsa yedek
    implementation("com.google.mlkit:text-recognition:16.0.1")
}
