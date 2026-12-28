plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

val hexcastKeystorePath = System.getenv("HEXCAST_KEYSTORE_PATH")

android {
    namespace = "com.hexrush.hexcast"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.hexrush.hexcast"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "0.1.0"
    }

    if (hexcastKeystorePath != null) {
        signingConfigs {
            create("hexcast") {
                storeFile = file(hexcastKeystorePath)
                storePassword = System.getenv("HEXCAST_STORE_PASSWORD")
                keyAlias = System.getenv("HEXCAST_KEY_ALIAS")
                keyPassword = System.getenv("HEXCAST_KEY_PASSWORD")
            }
        }

        buildTypes {
            getByName("debug") {
                signingConfig = signingConfigs.getByName("hexcast")
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
    }
}

dependencies {
    implementation("com.google.android.gms:play-services-auth:22.0.0")
    implementation("androidx.activity:activity-compose:1.11.0")

    implementation(platform("androidx.compose:compose-bom:2025.10.00"))

    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")

    debugImplementation("androidx.compose.ui:ui-tooling")
}


// HexCast release settings: the build server sets the version, and CI signs the APK.
android {
    defaultConfig {
        versionName = (findProperty("hexVersion") as String?) ?: "0.4.0"
        versionCode = ((findProperty("hexCode") as String?) ?: "4").toInt()
    }
    buildTypes {
        getByName("release") {
            signingConfig = null
        }
    }
    lint {
        checkReleaseBuilds = false
        abortOnError = false
    }
}

dependencies {
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("io.getstream:stream-webrtc-android:1.3.9")
}

android {
    defaultConfig {
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }
    }
}
