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
        versionCode = 7
        versionName = "0.5-stage2"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}
