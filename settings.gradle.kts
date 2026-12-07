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
        // NewPipe Extractor (YouTube stream resolution) is only published on JitPack.
        maven("https://jitpack.io") {
            content { includeGroup("com.github.TeamNewPipe") }
        }
    }
}

rootProject.name = "Sonora"
include(":app")
// A tiny media-browser client that walks the Android Auto tree on an emulator (dev tool, never shipped):
// ./gradlew -Pradioly.autotest :autotest:installDebug
if (providers.gradleProperty("radioly.autotest").isPresent) {
    include(":autotest")
    project(":autotest").projectDir = file("tools/autotest")
}
// Generates the Baseline Profile and times startup with and without it (dev tool, never shipped):
// ./gradlew -Pradioly.baselineprofile :baselineprofile:connectedBenchmarkAndroidTest
if (providers.gradleProperty("radioly.baselineprofile").isPresent) {
    include(":baselineprofile")
    project(":baselineprofile").projectDir = file("tools/baselineprofile")
}
