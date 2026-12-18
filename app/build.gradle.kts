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
        versionCode = 125
        versionName = "0.9.88"
    }

    // İmza anahtarı depoda durmaz: GitHub'daki gizli değerlerden (IMZA_ANAHTARI, IMZA_SIFRESI) derleme
    // sırasında gelir. Bu değerler yoksa (yerel derleme) Android'in kendi deneme anahtarı kullanılır.
    val imzaDosyasi: String? = System.getenv("IMZA_DOSYASI")
    val imzaSifresi: String? = System.getenv("IMZA_SIFRESI")
    val imzaVar = !imzaDosyasi.isNullOrBlank() && !imzaSifresi.isNullOrBlank()

    signingConfigs {
        if (imzaVar) create("sabit") {
            storeFile = file(imzaDosyasi!!)
            storePassword = imzaSifresi
            keyAlias = "tagasistan"
            keyPassword = imzaSifresi
        }
    }

    buildTypes {
        getByName("debug") {
            if (imzaVar) signingConfig = signingConfigs.getByName("sabit")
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
    testOptions {
        unitTests.isIncludeAndroidResources = true
    }
}

dependencies {
    // Ekrandan yazı tanıma (telefonda, internetsiz) — Martı mesajı yazı olarak okunamazsa yedek
    implementation("com.google.mlkit:text-recognition:16.0.1")
    // Android Auto: panel (Car App Library) ve araç kartları (NotificationCompat)
    implementation("androidx.car.app:app:1.4.0")
    implementation("androidx.core:core-ktx:1.12.0")
    // Abone QR kodu (yalnız kod üretimi; kamera / okuma yok)
    implementation("com.google.zxing:core:3.5.3")
    // Çekirdek mantığın (rota doğrulama, iş sırası) kayıtlarla sınandığı testler
    testImplementation("junit:junit:4.13.2")
    // Ekran çizim testleri (perde, baloncuk, grafikler): yalnız testte, APK'ya girmez
    testImplementation("org.robolectric:robolectric:4.13")
}
