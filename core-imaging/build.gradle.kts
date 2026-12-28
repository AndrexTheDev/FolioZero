plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
}

android {
    namespace = "dev.foliozero.imaging"
    compileSdk = 35
    // NDK r28+: 16-KB-ELF-Alignment per Default (Android-15-Vorgabe).
    ndkVersion = "28.2.13676358"

    defaultConfig {
        minSdk = 29
        // 16-KB-Page-Size: kein Legacy-Packaging (siehe gradle.properties).
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        consumerProguardFiles("consumer-rules.pro")
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }
    kotlinOptions { jvmTarget = "21" }
    packaging { jniLibs { useLegacyPackaging = false } }
}

dependencies {
    implementation(project(":core-model"))
    implementation(libs.androidx.camera.core)
    implementation(libs.androidx.camera.camera2)
    implementation(libs.androidx.camera.lifecycle)
    implementation(libs.androidx.camera.view)
    implementation(libs.androidx.core.ktx)
    implementation(libs.opencv)
    // PdfiumAndroidKt (Apache-2.0) erst nach 16KB-Alignment-Nachweis aktivieren:
    // implementation(libs.pdfium.android)
    testImplementation(libs.junit)
}
