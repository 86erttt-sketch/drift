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
        versionCode = 54
        versionName = "2.22-challenger-balanced-drift"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}
