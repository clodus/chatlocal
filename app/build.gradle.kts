plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

val fixedKeystoreFile = file("keystore/localollama.jks")

android {
    namespace = "com.example.localollama"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.example.localollama"
        minSdk = 26
        targetSdk = 35
        versionCode = 3
        versionName = "2.1"

        ndk {
            abiFilters += listOf("arm64-v8a", "x86_64")
        }
    }

    androidResources {
        noCompress += listOf("task", "bin", "tflite", "gguf", "litertlm")
    }

    signingConfigs {
        if (fixedKeystoreFile.exists()) {
            create("fixedLocalKey") {
                storeFile = fixedKeystoreFile
                storePassword = "localollama123"
                keyAlias = "localollama"
                keyPassword = "localollama123"
            }
        }
    }

    buildTypes {
        debug {
            if (fixedKeystoreFile.exists()) {
                signingConfig = signingConfigs.getByName("fixedLocalKey")
            }
        }
        release {
            isMinifyEnabled = false
            signingConfig = if (fixedKeystoreFile.exists()) {
                signingConfigs.getByName("fixedLocalKey")
            } else {
                signingConfigs.getByName("debug")
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
    }

    packaging {
        jniLibs {
            pickFirsts += listOf("**/libc++_shared.so")
        }
        resources {
            pickFirsts += listOf(
                "META-INF/versions/9/OSGI-INF/MANIFEST.MF",
                "**/OSGI-INF/MANIFEST.MF"
            )
            excludes += listOf(
                "/META-INF/{AL2.0,LGPL2.1}",
                "/META-INF/DEPENDENCIES",
                "/META-INF/INDEX.LIST",
                "/META-INF/LICENSE*",
                "/META-INF/NOTICE*",
                "/META-INF/*.SF",
                "/META-INF/*.DSA",
                "/META-INF/*.RSA",
                "META-INF/*.SF",
                "META-INF/*.DSA",
                "META-INF/*.RSA"
            )
        }
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.ui)
    implementation(libs.androidx.ui.graphics)
    implementation(libs.androidx.material3)
    implementation(libs.androidx.material.icons.core)
    implementation(libs.mediapipe.tasks.genai)
    implementation(libs.guava)

    // Analyse locale hors-ligne des PDF et des Images (OCR + détection visuelle intégrés à l'APK)
    implementation(libs.pdfbox.android)
    implementation(libs.mlkit.text.recognition)
    implementation(libs.mlkit.image.labeling)
    implementation(libs.play.services.tasks)
}
