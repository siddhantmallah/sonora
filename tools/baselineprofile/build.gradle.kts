// Dev tool: generates Radioly's Baseline Profile (the classes and methods compiled ahead of time on install, so the
// app starts and scrolls fast from the first launch). Never shipped. Run on an emulator or phone (Android 13+):
//   ./gradlew -Pradioly.baselineprofile :baselineprofile:connectedBenchmarkAndroidTest
// then copy the generated profile to app/src/main/baseline-prof.txt (see tools/baselineprofile/README.md).
plugins {
    id("com.android.test")
}

android {
    namespace = "com.radioly.baselineprofile"
    compileSdk = 37
    targetProjectPath = ":app"

    defaultConfig {
        minSdk = 28
        targetSdk = 36
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        // The GitHub build has every screen (the others hide YouTube Music).
        missingDimensionStrategy("store", "github")
    }

    buildTypes {
        // Runs against the app's "benchmark" build: release, but without R8, so the profile names the real classes.
        create("benchmark") {
            isDebuggable = true
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += listOf("release")
        }
    }

    experimentalProperties["android.experimental.self-instrumenting"] = true

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
}

dependencies {
    implementation("androidx.test.ext:junit:1.2.1")
    implementation("androidx.test.uiautomator:uiautomator:2.3.0")
    implementation("androidx.benchmark:benchmark-macro-junit4:1.4.1")
}

androidComponents {
    beforeVariants(selector().all()) { it.enable = it.buildType == "benchmark" }
}
