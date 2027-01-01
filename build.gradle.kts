plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}
android {
    namespace = "com.example.usbvault"
    compileSdk = 35
    defaultConfig {
        applicationId = "com.example.usbvault"
        minSdk = 26
        targetSdk = 35
        versionCode = 2
        versionName = "1.0"
    }
}
dependencies {
    implementation("androidx.documentfile:documentfile:1.0.1")
}
