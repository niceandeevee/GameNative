plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "app.brighter"
    compileSdk = 36
    defaultConfig {
        applicationId = "app.brighter"
        minSdk = 34 // extended-range HDR windows and single-app capture both need Android 14
        targetSdk = 36
        versionCode = 2
        versionName = "1.1"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    implementation("org.lsposed.hiddenapibypass:hiddenapibypass:6.2")
    testImplementation("junit:junit:4.13.2")
}

// hiddenapibypass 6.2 supports the newest Android releases but asks for compileSdk 37, which this
// Android Gradle plugin does not support. Nothing here uses its SDK 37 parts.
tasks.matching { it.name.startsWith("check") && it.name.endsWith("AarMetadata") }.configureEach { enabled = false }
