import java.util.Properties

plugins {
    // AGP 9 compiles Kotlin itself; the root build pins the Kotlin Gradle plugin version.
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
}

android {
    namespace = "com.sonora.player"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.sonora.player"
        minSdk = 26
        targetSdk = 36
        versionCode = 39
        versionName = "1.11.0"
        // Service keys built into the app, read from secrets.properties (kept out of Git). Users never enter them.
        val secrets = Properties().apply {
            val f = rootProject.file("secrets.properties")
            if (f.exists()) f.inputStream().use { load(it) }
        }
        buildConfigField("String", "TOMTOM_KEY", "\"${secrets.getProperty("tomtom.key", "").trim()}\"")
        // Concerts near you (Bandsintown). Left out: the shelf doesn't show.
        buildConfigField("String", "CONCERTS_KEY", "\"${secrets.getProperty("bandsintown.key", "").trim()}\"")
        // Radioly's own services at radioly.in that are set up (any of: translate, identify, social). One that isn't
        // listed isn't shown in the app. For testing: -Pradioly.services=… and -Pradioly.api=http://localhost:8791/api
        buildConfigField("String", "SERVICES", "\"${providers.gradleProperty("radioly.services").getOrElse(secrets.getProperty("radioly.services", "").trim())}\"")
        buildConfigField("String", "API_BASE", "\"${providers.gradleProperty("radioly.api").getOrElse("https://radioly.in/api")}\"")
        // The map engine is native code: ship phones' ARM builds only (keeps the APK small).
        ndk {
            abiFilters += listOf("arm64-v8a", "armeabi-v7a")
            // Emulator testing only (-Pradioly.x86): x86_64 system images can't run ARM code.
            if (providers.gradleProperty("radioly.x86").isPresent) abiFilters += "x86_64"
        }
    }

    // Compress the map engine's native code inside the APK: a much smaller download from GitHub.
    packaging { jniLibs { useLegacyPackaging = true } }

    // Release signing: a private key kept out of Git (keystore.properties + sonora-release.jks in the project root).
    // Without them (e.g. a fresh clone) GitHub and Play release builds fall back to the debug key so they still
    // install. The F-Droid build is left unsigned: F-Droid builds it from source and signs it itself.
    val keyProps = Properties().apply {
        val f = rootProject.file("keystore.properties")
        if (f.exists()) f.inputStream().use { load(it) }
    }
    signingConfigs {
        if (keyProps.getProperty("storeFile") != null) {
            create("release") {
                storeFile = rootProject.file(keyProps.getProperty("storeFile"))
                storePassword = keyProps.getProperty("storePassword")
                keyAlias = keyProps.getProperty("keyAlias")
                keyPassword = keyProps.getProperty("keyPassword")
            }
        }
    }

    // Two builds of the same app:
    //  github: the full app, sideloaded from GitHub Releases / radioly.in. YouTube Music, offline downloads and the
    //          self-updater live here only.
    //  play:   the Google Play build. No YouTube, no downloads, no self-updating, no install permissions (Play
    //          policy), its own app id so it installs beside the GitHub build. Internet radio is in both.
    // The flags are compile-time constants, so R8 strips every YouTube and updater path out of the play build.
    //  fdroid: the GitHub app (same app id, YouTube Music and downloads) built only from free software, for F-Droid:
    //          no Google Cast (Play services; DLNA casting stays) and no self-updater (F-Droid updates it).
    // Google Cast lives in src/gms (GitHub and Play), with an empty stand-in in src/fdroid; the YouTube stream
    // resolver lives in src/youtube (GitHub and F-Droid), with a stand-in in src/play.
    val releaseSigning = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
    flavorDimensions += "store"
    productFlavors {
        create("github") {
            dimension = "store"
            signingConfig = releaseSigning
            buildConfigField("boolean", "YOUTUBE", "true")
            buildConfigField("boolean", "SELF_UPDATE", "true")
            buildConfigField("boolean", "PLAY", "false")
        }
        create("play") {
            dimension = "store"
            applicationId = "com.radioly.app"
            signingConfig = releaseSigning
            buildConfigField("boolean", "YOUTUBE", "false")
            buildConfigField("boolean", "SELF_UPDATE", "false")
            buildConfigField("boolean", "PLAY", "true")
        }
        create("fdroid") {
            dimension = "store"
            buildConfigField("boolean", "YOUTUBE", "true")
            buildConfigField("boolean", "SELF_UPDATE", "false")
            buildConfigField("boolean", "PLAY", "false")
            // Never a built-in service key: F-Droid builds without secrets.properties, and our signed copy has to
            // match its build byte for byte. Live traffic still works with a key the user enters in Settings.
            buildConfigField("String", "TOMTOM_KEY", "\"\"")
            buildConfigField("String", "CONCERTS_KEY", "\"\"")
            buildConfigField("String", "SERVICES", "\"\"")
        }
    }
    sourceSets {
        named("github") { kotlin.directories += listOf("src/youtube/java", "src/gms/java") }
        named("fdroid") { kotlin.directories += "src/youtube/java" }
        named("play") { kotlin.directories += "src/gms/java" }
    }

    // No Google-encrypted dependency report inside APKs (F-Droid can't read it; Play still gets it in bundles).
    dependenciesInfo {
        includeInApk = false
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
        // Only for generating the Baseline Profile (tools/baselineprofile): the release app without R8, so the profile
        // names Radioly's real classes. R8 rewrites app/src/main/baseline-prof.txt for the minified release itself.
        if (providers.gradleProperty("radioly.baselineprofile").isPresent) create("benchmark") {
            initWith(getByName("release"))
            isMinifyEnabled = false
            isShrinkResources = false
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += listOf("release")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
        // NewPipe Extractor uses newer java.* APIs.
        isCoreLibraryDesugaringEnabled = true
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    lint {
        // Media3 marks much of its advanced audio API as @UnstableApi; we opt in deliberately.
        disable += "UnsafeOptInUsageError"
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
        optIn.addAll(
            "androidx.compose.material3.ExperimentalMaterial3Api",
            "androidx.compose.foundation.ExperimentalFoundationApi",
        )
    }
}

// Room finds its generated database class by name at run time, so a build without it still compiles, and R8 then strips
// nearly the whole app. The code generator has once "succeeded" with no output, which the build cache then reused. This
// check has no outputs of its own, so it runs in every build, cached or not.
androidComponents {
    // The microphone is only for "Identify a song": a build that doesn't offer it doesn't ask for the permission either.
    val services = providers.gradleProperty("radioly.services").getOrElse(
        Properties().apply { rootProject.file("secrets.properties").let { f -> if (f.exists()) f.inputStream().use { load(it) } } }
            .getProperty("radioly.services", ""),
    ).split(',').map { it.trim() }
    onVariants { variant ->
        if (variant.flavorName == "fdroid" || "identify" !in services)
            variant.sources.manifests.addStaticManifestFile("src/noidentify/AndroidManifest.xml")
        val name = variant.name.replaceFirstChar { it.uppercase() }
        val generated = layout.buildDirectory.dir("generated/ksp/${variant.name}/kotlin")
        val check = tasks.register("check${name}Database") {
            dependsOn("ksp${name}Kotlin")
            val dir = generated
            doLast {
                val file = dir.get().file("com/sonora/player/data/db/SonoraDatabase_Impl.kt").asFile
                if (!file.exists()) throw GradleException(
                    "Room's database code is missing for this build. Run: gradlew ksp${name}Kotlin --rerun --no-build-cache"
                )
            }
        }
        tasks.matching { it.name == "compile${name}Kotlin" }.configureEach { dependsOn(check) }
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.activity.compose)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.ui)
    implementation(libs.androidx.ui.graphics)
    implementation(libs.androidx.ui.tooling.preview)
    implementation(libs.androidx.foundation)
    implementation(libs.androidx.material3)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.lucide)
    implementation(libs.coil.compose)
    implementation(libs.androidx.palette)
    // Foldables: where the fold is and how the phone is held (tabletop / book).
    implementation(libs.androidx.window)

    implementation(libs.androidx.media3.exoplayer)
    implementation(libs.androidx.media3.session)
    // Google Cast runs on Play services: GitHub and Play builds only (the F-Droid build casts over DLNA).
    "githubImplementation"(libs.androidx.media3.cast)
    "playImplementation"(libs.androidx.media3.cast)
    // Internet radio: many stations stream HLS.
    implementation(libs.androidx.media3.hls)
    implementation(libs.androidx.ui.text.google.fonts)
    implementation(libs.maplibre.android)
    implementation(libs.androidx.glance.appwidget)
    implementation(libs.androidx.glance.material3)

    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)
    implementation(libs.androidx.datastore.preferences)

    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.coroutines.guava)

    // YouTube Music (GitHub and F-Droid builds: Play doesn't allow it)
    "githubImplementation"(libs.newpipe.extractor)
    "fdroidImplementation"(libs.newpipe.extractor)
    implementation(libs.okhttp)
    implementation(libs.androidx.media3.okhttp)
    implementation(libs.coil.network.okhttp)
    coreLibraryDesugaring(libs.desugar.jdk.libs)

    // Frosted-glass bars
    implementation(libs.haze)
    implementation(libs.haze.blur)
    // Reads and writes the tags inside music files (the tag editor).
    implementation(libs.taglib)

    debugImplementation(libs.androidx.ui.tooling)
    testImplementation(libs.junit)
    // A real XML pull parser for testing the podcast feed reader off the phone.
    testImplementation("net.sf.kxml:kxml2:2.3.0")
    // The real org.json for unit tests (Android's is a stub off the device).
    testImplementation("org.json:json:20250517")
}
