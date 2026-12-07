// Dev tool: a plain MediaBrowser client (the same framework API Android Auto uses) that walks Radioly's car tree
// and logs it. Never shipped. With -Pautotest.asAuto it installs under Android Auto's package name, so Radioly treats
// it as a car (car-only buttons, cover grants) — emulator use only.
plugins {
    alias(libs.plugins.android.application)
}

android {
    namespace = "com.radioly.autotest"
    compileSdk = 37
    defaultConfig {
        applicationId = if (providers.gradleProperty("autotest.asAuto").isPresent) "com.google.android.projection.gearhead" else "com.radioly.autotest"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "1"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
}

dependencies {
    implementation("androidx.media:media:1.7.1")
}
