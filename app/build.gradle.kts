plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// Nomor versi naik otomatis: workflow GitHub Actions mengisi
// PLA_VERSION_CODE = 10000 + nomor run dan PLA_VERSION_NAME = 1.2.<nomor run>.
// Tanpa env dipakai nilai katalog terakhir (versionCode 5 / 1.2.0).
val plaVersionCode = System.getenv("PLA_VERSION_CODE")?.toIntOrNull() ?: 5
val plaVersionName = System.getenv("PLA_VERSION_NAME")?.takeIf { it.isNotBlank() } ?: "1.2.0"

android {
    namespace = "com.pla.smartvision"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.pla.smartvision"
        minSdk = 24
        targetSdk = 34
        versionCode = plaVersionCode
        versionName = plaVersionName
    }

    signingConfigs {
        create("plaRelease") {
            val keystorePath = System.getenv("PLA_KEYSTORE_FILE")
            if (!keystorePath.isNullOrBlank()) {
                storeFile = file(keystorePath)
                storePassword = System.getenv("PLA_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("PLA_KEY_ALIAS")
                keyPassword = System.getenv("PLA_KEY_PASSWORD") ?: System.getenv("PLA_KEYSTORE_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            signingConfig = signingConfigs.getByName("plaRelease")
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    // Antarmuka Compose Material 3 dengan sistem desain PLA bersama
    // (id.pla.design.PlaDesign), sama persis dengan PLA Installer
    // dan PLA Store. Layar kamera tetap Views (PreviewView).
    buildFeatures {
        viewBinding = false
        compose = true
    }
    composeOptions {
        kotlinCompilerExtensionVersion = "1.5.14"
    }
    // Uji semantik Standar Akses PLA berjalan di JVM (Robolectric)
    // di CI, tanpa emulator: pohon semantik yang sama yang dibaca
    // pembaca layar diperiksa sebelum rilis.
    testOptions {
        unitTests {
            isIncludeAndroidResources = true
        }
    }
    lint {
        abortOnError = true
    }
    // Model dibaca lewat assets.openFd dan dipetakan langsung;
    // aset tflite wajib tidak terkompresi di dalam APK.
    androidResources {
        noCompress += "tflite"
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.09.00")
    implementation(composeBom)
    testImplementation(composeBom)

    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.activity:activity-compose:1.9.2")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")
    implementation("androidx.constraintlayout:constraintlayout:2.1.4")

    val camerax = "1.4.0"
    implementation("androidx.camera:camera-core:$camerax")
    implementation("androidx.camera:camera-camera2:$camerax")
    implementation("androidx.camera:camera-lifecycle:$camerax")
    implementation("androidx.camera:camera-view:$camerax")

    // Tanpa ML Kit Google sama sekali: wajah BlazeFace tertanam,
    // uang dua model PLA sendiri, pelurusan kontur Kotlin sendiri.
    // Model TFLite di assets: pengenal gambar uang dan detektor wajah.
    implementation("org.tensorflow:tensorflow-lite:2.14.0")

    debugImplementation("androidx.compose.ui:ui-test-manifest")
    testImplementation("junit:junit:4.13.2")
    testImplementation("androidx.compose.ui:ui-test-junit4")
    testImplementation("androidx.test.ext:junit:1.2.1")
    testImplementation("org.robolectric:robolectric:4.13")
}