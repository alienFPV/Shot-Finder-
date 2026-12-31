import java.net.URI

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}
android {
    namespace = "pl.shotfinder.app"
    compileSdk = 35
    defaultConfig {
        applicationId = "pl.shotfinder.pro"
        minSdk = 29
        targetSdk = 35
        versionCode = 16
        versionName = "6.0"
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true }
}
dependencies {
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.lifecycle:lifecycle-livedata-core:2.8.7")
    val camerax = "1.4.1"
    implementation("androidx.camera:camera-camera2:$camerax")
    implementation("androidx.camera:camera-lifecycle:$camerax")
    implementation("androidx.camera:camera-view:$camerax")
    implementation("com.google.mlkit:object-detection:17.0.2")
    implementation("com.google.mediapipe:tasks-vision:0.10.21")
    implementation("org.tensorflow:tensorflow-lite:2.16.1")
}

// Downloads the model during the build (it is not kept in the repository).
val model = file("src/main/assets/efficientdet_lite0.tflite")
val fetchModel = tasks.register("fetchModel") {
    doLast {
        if (!model.exists()) {
            model.parentFile.mkdirs()
            val part = File(model.path + ".part")
            URI("https://storage.googleapis.com/mediapipe-models/object_detector/efficientdet_lite0/int8/1/efficientdet_lite0.tflite")
                .toURL().openStream().use { input -> part.outputStream().use { input.copyTo(it) } }
            check(part.renameTo(model)) { "Could not save the model" }
        }
    }
}
tasks.named("preBuild") { dependsOn(fetchModel) }
