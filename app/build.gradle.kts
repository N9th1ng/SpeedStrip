plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "app.speedstrip"
    compileSdk = 35
    buildToolsVersion = "35.0.0"

    defaultConfig {
        applicationId = "app.speedstrip"
        // DiLink head units run Android 9/10; 26 is the first API with TYPE_APPLICATION_OVERLAY.
        minSdk = 26
        targetSdk = 35
        versionCode = 8
        versionName = "0.7.1"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    // The ADB client is our own (car/AdbLink.kt), using the handshake and plain `shell:` service that
    // BYDMate uses on DiLink 5 (the dadb library always used shell v2 and never got through on the car).
    testImplementation("junit:junit:4.13.2")
    // The Android SDK has org.json built in; plain JVM unit tests need the real thing (map/Overpass.kt).
    testImplementation("org.json:json:20240303")
}
