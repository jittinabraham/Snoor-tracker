plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "app.snoretracker"
    compileSdk = 35

    defaultConfig {
        applicationId = "app.snoretracker"
        minSdk = 26
        targetSdk = 35
        versionCode = 2
        versionName = "1.1"
    }

    // A fixed key kept in the repo, so every build can install over the previous one.
    // (Fine for a personal app; use a private key if you ever publish to the Play Store.)
    signingConfigs {
        create("shared") {
            storeFile = file("snoretracker.keystore")
            storePassword = "snoretracker"
            keyAlias = "snoretracker"
            keyPassword = "snoretracker"
        }
    }

    buildTypes {
        debug {
            signingConfig = signingConfigs.getByName("shared")
        }
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("shared")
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

// No third-party libraries: the app uses only the Android framework.
