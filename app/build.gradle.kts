import java.io.File

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "dev.foliozero.app"
    compileSdk = 36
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
    // graphics-path 1.1.0 statt BOM-Pin 1.0.1: dessen libandroidx.graphics.path.so
    // hat ein nicht-16KB-aligned GNU_RELRO-Ende (CI-Check scripts/check_16kb.py).
    implementation(libs.androidx.graphics.path)

    testImplementation(libs.junit)
    debugImplementation("androidx.compose.ui:ui-tooling")
}

// ---------------------------------------------------------------------------
// 16-KB-Fix fuer libc++_shared.so:
// Mehrere AARs (u. a. OpenCV) liefern eine eigene, nur 4-KB-aligned
// libc++_shared.so mit; AGP wuerde diese in die APK packen (0x1000 LOAD).
// Stattdessen stellt die App die 16-KB-aligned Kopie aus dem installierten
// NDK-r28+-sysroot als eigene jniLibs bereit (Projektquellen gewinnen beim
// Merge gegen AAR-Kopien desselben Pfads). Kein Binary im Repo noetig.
// ---------------------------------------------------------------------------
val copyAlignedLibcxxShared = tasks.register<Copy>("copyAlignedLibcxxShared") {
    description = "Stellt die 16-KB-aligned libc++_shared.so des NDK-sysroot als jniLibs bereit"
    into(layout.buildDirectory.dir("generated/libcxx"))
    fun sysrootLib(ndk: File, triple: String): File {
        val prebuiltDir = File(ndk, "toolchains/llvm/prebuilt")
        val hostTag = prebuiltDir.listFiles()
            ?.firstOrNull { it.isDirectory }
            ?.name ?: "linux-x86_64"
        return File(prebuiltDir, "$hostTag/sysroot/usr/lib/$triple")
    }
    val ndkProvider = provider { android.ndkDirectory }
    from(ndkProvider.map { sysrootLib(it, "aarch64-linux-android") }) {
        include("libc++_shared.so")
        into("arm64-v8a")
    }
    from(ndkProvider.map { sysrootLib(it, "x86_64-linux-android") }) {
        include("libc++_shared.so")
        into("x86_64")
    }
}

android {
    sourceSets {
        getByName("main") {
            jniLibs.srcDir(layout.buildDirectory.dir("generated/libcxx"))
        }
    }
}

// Kopie muss vor dem JNI-Merge laufen (alle Varianten).
tasks.matching { it.name.contains("JniLib") }.configureEach {
    dependsOn(copyAlignedLibcxxShared)
}
