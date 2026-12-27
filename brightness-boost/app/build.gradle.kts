plugins {
    id("com.android.application")
}

android {
    namespace = "app.brighter"
    compileSdk = 37
    defaultConfig {
        applicationId = "app.brighter"
        minSdk = 34 // extended-range HDR windows and single-app capture both need Android 14
        targetSdk = 37
        versionCode = 4
        versionName = "1.3"
    }
    buildFeatures { buildConfig = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation("org.lsposed.hiddenapibypass:hiddenapibypass:6.2")
    testImplementation("junit:junit:4.13.2")
}
