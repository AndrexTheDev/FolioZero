pluginManagement {
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        // Tesseract4Android wird nur via JitPack ausgeliefert (README).
        maven { url = uri("https://jitpack.io") }
    }
}

rootProject.name = "FolioZero"

include(
    ":app",
    ":core-model",
    ":core-storage",
    ":core-imaging",
    ":engine-api",
    ":engine-fast-ocr",
    ":engine-vlm-htr",
    ":core-export",
    ":feature-server-bridge",
)
