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
        versionCode = 12
        versionName = "0.7-env-realism"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}
