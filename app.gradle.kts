plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.example.shutoku"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.example.shutoku"
        minSdk = 24
        targetSdk = 34
        versionCode = 17
        versionName = "0.9-jp-city-overhaul"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}
