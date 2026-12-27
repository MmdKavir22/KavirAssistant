import java.io.File
import java.net.URL
import java.security.MessageDigest

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// The Parisa and Mana voice models (tiny-ava, about 48 MB) are too large to upload through the
// GitHub website, so the build downloads them from one fixed commit and checks every byte.
val avaAssets = layout.buildDirectory.dir("ava-assets").get().asFile
val avaSource = "https://raw.githubusercontent.com/mallahyari/tiny-ava/188fd27c7df8a3672f06ccc172885916256b87e6/android-app/app/src/main/assets/"
val avaFiles = mapOf(
    "models/g2p_encoder.onnx" to "aa22db88525e657f1c1d44ba55ebb1e7e08d8693dcc6a5a22a5c053b518a600f",
    "models/g2p_decoder.onnx" to "8d6635098a78d9c3c6af4fb0d01f7b6a5f3d4396fc10b0e61959b384c237a4bc",
    "models/tiny-ava-v2.onnx" to "ee49d4f51882cd7acbcd28ce7ace570e47897018d03db410b6b883bcc818bed2",
    "models/en/lexicon_en.tsv" to "3fc930345c6b3cabc533981c4b212fa309eec83913fcdbd42919338270d64b06",
)

val fetchAvaModels by tasks.registering {
    doLast {
        fun sha256(f: File) = MessageDigest.getInstance("SHA-256")
            .digest(f.readBytes()).joinToString("") { "%02x".format(it) }
        for ((path, expected) in avaFiles) {
            val target = File(avaAssets, path)
            if (target.isFile && sha256(target) == expected) continue
            target.parentFile.mkdirs()
            logger.lifecycle("Downloading $path")
            URL(avaSource + path).openStream().use { input -> target.outputStream().use { input.copyTo(it) } }
            check(sha256(target) == expected) { "Checksum mismatch for $path" }
        }
    }
}
tasks.matching { it.name == "preBuild" }.configureEach { dependsOn(fetchAvaModels) }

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
        // Phones only: leaving out the x86 copies of ONNX Runtime and Vosk keeps the APK much smaller.
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }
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

    // ONNX models are copied out of the APK as they are; compressing them gains almost nothing.
    androidResources { noCompress += "onnx" }
    sourceSets["main"].assets.srcDir(avaAssets)
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")
    // Vosk offline speech recognition (models are NOT bundled, see README)
    implementation("net.java.dev.jna:jna:5.13.0@aar")
    implementation("com.alphacephei:vosk-android:0.3.47")
    // Runs the built-in Persian voices (see the voice package).
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.20.0")
}
