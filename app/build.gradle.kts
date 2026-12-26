plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.kavir.assistant"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.kavir.assistant"
        minSdk = 26
        targetSdk = 34
        // The GitHub workflow passes its run number, so every build has a higher version.
        versionCode = (project.findProperty("appVersionCode") as String?)?.toIntOrNull() ?: 1
        versionName = (project.findProperty("appVersionName") as String?) ?: "1.0.0"
    }

    // One fixed key for every build. Android only installs an update over an app signed with the same key.
    signingConfigs {
        create("kavir") {
            storeFile = file("kavir.jks")
            storePassword = "kavirassistant"
            keyAlias = "kavir"
            keyPassword = "kavirassistant"
        }
    }

    // "user" is the app for everyone; "admin" adds the owner's publishing panel and installs beside it.
    flavorDimensions += "role"
    productFlavors {
        create("user") { dimension = "role" }
        create("admin") {
            dimension = "role"
            applicationIdSuffix = ".admin"
        }
    }

    buildTypes {
        getByName("debug") {
            signingConfig = signingConfigs.getByName("kavir")
        }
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
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")
    // Vosk offline speech recognition (models are NOT bundled, see README)
    implementation("net.java.dev.jna:jna:5.13.0@aar")
    implementation("com.alphacephei:vosk-android:0.3.47")
}
