plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "dev.foliozero.app"
    compileSdk = 35
    // NDK r28+: 16-KB-ELF-Alignment per Default (Android-15-Vorgabe).
    ndkVersion = "28.2.13676358"

    defaultConfig {
        applicationId = "dev.foliozero.app"
        minSdk = 29
        targetSdk = 35
        versionCode = 1
        versionName = "0.1.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        // Auftrags-Fokus: arm64-v8a (16-KB-Page-Size kompatible Native-Libs).
        ndk { abiFilters += listOf("arm64-v8a") }
        vectorDrawables { useSupportLibrary = true }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
        debug {
            // Emulatoren (x86_64) nur im Debug erlauben, damit UI-Tests möglich sind.
            ndk { abiFilters += listOf("x86_64") }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }
    kotlinOptions { jvmTarget = "21" }
    buildFeatures { compose = true }
    // 16-KB-Page-Size (Android 15+): keine Legacy-JNI-Packung.
    packaging { jniLibs { useLegacyPackaging = false } }
}

dependencies {
    implementation(project(":core-model"))
    implementation(project(":core-storage"))
    implementation(project(":core-imaging"))
    implementation(project(":engine-api"))
    implementation(project(":engine-fast-ocr"))
    implementation(project(":engine-vlm-htr"))
    implementation(project(":core-export"))
    // Optionale Server-Bridge: im APK enthalten (Code), aber per Settings deaktiviert.
    // Wer sie komplett herauslösen will, entfernt diese Zeile und den Bridge-Tab.
    implementation(project(":feature-server-bridge"))

    implementation(platform(libs.androidx.compose.bom))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.camera.view)
    implementation(libs.kotlinx.coroutines.android)
    // Direkte Nutzung in der App (Room-Builder, OpenCVLoader-Init) —
    // die Module deklarieren sie als implementation (nicht sichtbar).
    implementation(libs.androidx.room.runtime)
    implementation(libs.opencv)

    testImplementation(libs.junit)
    debugImplementation("androidx.compose.ui:ui-tooling")
}
