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
            // İmza anahtarı ve şifreleri depoda değil, GitHub Actions gizli değerlerinde.
            // Derleme adımı anahtarı KEYSTORE_FILE yoluna yazar.
            storeFile = file(System.getenv("KEYSTORE_FILE") ?: "imza.jks")
            storePassword = System.getenv("KEYSTORE_PASSWORD")
            keyAlias = System.getenv("KEY_ALIAS")
            keyPassword = System.getenv("KEY_PASSWORD")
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
