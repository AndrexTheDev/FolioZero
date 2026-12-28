plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
}

android {
    namespace = "dev.foliozero.vlm"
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
    implementation(project(":engine-api"))
    implementation(libs.kotlinx.coroutines.android)
    // Phase 4 (Geraet): implementation(libs.llamacpp.kotlin) — API/Artefakt verifizieren.
    testImplementation(libs.junit)
}
