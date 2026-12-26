plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "id.nathanapple.carmirror"
    compileSdk = 35
    defaultConfig {
        applicationId = "id.nathanapple.carmirror"
        minSdk = 35 // Android Auto parked apps need Android 15
        targetSdk = 35
        versionCode = 5
        versionName = "1.4"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }

dependencies {
    implementation("com.google.zxing:core:3.5.3") // Draws the live view QR code.
    testImplementation("junit:junit:4.13.2")
}
