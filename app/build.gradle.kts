plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "app.layby"
    compileSdk = 35

    defaultConfig {
        applicationId = "app.mg3yaz"
        minSdk = 26
        targetSdk = 35
        versionCode = 25
        versionName = "3.0-mg3"
    }

    // Release signing: the key is never stored in the repository. GitHub Actions passes it in from
    // repository secrets (see docs/RELEASING.md). Without it, release builds fall back to the debug key.
    val keystore = System.getenv("LAYBY_KEYSTORE")
    signingConfigs {
        // mg3Yaz CI: the same debug key for every build (kept by the workflow), so updates install over the old app.
        System.getenv("MG3_DEBUG_KEY")?.let { f -> if (file(f).exists()) getByName("debug") { storeFile = file(f) } }
        if (keystore != null) create("release") {
            storeFile = file(keystore)
            storePassword = System.getenv("LAYBY_KEYSTORE_PASSWORD")
            keyAlias = System.getenv("LAYBY_KEY_ALIAS")
            keyPassword = System.getenv("LAYBY_KEY_PASSWORD")
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = if (keystore != null) signingConfigs.getByName("release") else signingConfigs.getByName("debug")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    implementation("androidx.car.app:app:1.4.0")
    implementation("androidx.car.app:app-projected:1.4.0")
    implementation("androidx.activity:activity-ktx:1.9.3")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("androidx.webkit:webkit:1.12.1")
    // Live TV: player (HLS + MPEG-TS) and background checks of the sources
    implementation("androidx.media3:media3-exoplayer:1.4.1")
    implementation("androidx.media3:media3-exoplayer-hls:1.4.1")
    implementation("androidx.work:work-runtime-ktx:2.9.1")
    // Subtitles on screen, and Chromecast
    implementation("androidx.media3:media3-ui:1.4.1")
    implementation("com.google.android.gms:play-services-cast-framework:21.5.0")
    implementation("androidx.mediarouter:mediarouter:1.7.0")
}

// Convenience: running the unit-test task in Android Studio also produces the installable APK
// (app/build/outputs/apk/debug/app-debug.apk).
tasks.matching { it.name == "testDebugUnitTest" }.configureEach { dependsOn("assembleDebug") }
