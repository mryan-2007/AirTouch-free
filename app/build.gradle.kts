import java.net.URI
import java.security.MessageDigest

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val prepareLicense by tasks.registering(Copy::class) {
    from(rootProject.file("LICENSE"))
    into(layout.buildDirectory.dir("generated/licenseAssets"))
}

android {
    namespace = "dev.gestureos"
    compileSdk = 35
    buildToolsVersion = "35.0.0"

    defaultConfig {
        applicationId = "dev.gestureos"
        minSdk = 33
        targetSdk = 35
        versionCode = 15
        versionName = "0.3.0"
        // Keep both supported ARM architectures.
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { viewBinding = true; buildConfig = true }
    androidResources { noCompress += "task" }
    lint {
        warningsAsErrors = true
        abortOnError = true

        // This prototype deliberately targets API 35.
        // Revisit when upgrading the Android target.
        disable += "OldTargetApi"

        disable += "GradleDependency"
        disable += "ChromeOsAbiSupport"
    }
    sourceSets["main"].assets.srcDir(layout.buildDirectory.dir("generated/modelAssets"))
    sourceSets["main"].assets.srcDir(layout.buildDirectory.dir("generated/licenseAssets"))
}

// The model is fetched at BUILD time, verified, and bundled in the APK. No runtime network.
fun sha256(file: File) = MessageDigest.getInstance("SHA-256").digest(file.readBytes())
    .joinToString("") { "%02x".format(it) }

fun prepareModel(taskName: String, model: String, modelSha256: String) = tasks.register(taskName) {
    val modelUrl = "https://storage.googleapis.com/mediapipe-models/$model/$model/float16/1/$model.task"
    val modelFile = layout.buildDirectory.file("generated/modelAssets/$model.task")
    inputs.property("url", modelUrl)
    inputs.property("sha256", modelSha256)
    outputs.file(modelFile)
    outputs.upToDateWhen { modelFile.get().asFile.let { it.isFile && sha256(it) == modelSha256 } }
    doLast {
        val destination = modelFile.get().asFile
        if (destination.isFile && sha256(destination) == modelSha256) return@doLast
        destination.parentFile.mkdirs()
        val temporary = File(destination.parentFile, "$model.download")
        try {
            val connection = URI(modelUrl).toURL().openConnection().apply {
                connectTimeout = 30_000
                readTimeout = 60_000
            }
            connection.getInputStream().use { input -> temporary.outputStream().use { input.copyTo(it) } }
            check(sha256(temporary) == modelSha256) { "$model checksum mismatch; refusing to package it." }
            temporary.copyTo(destination, overwrite = true)
        } finally {
            temporary.delete()
        }
    }
}
val prepareHandModel = prepareModel("prepareHandModel", "hand_landmarker",
    "fbc2a30080c3c557093b5ddfc334698132eb341044ccee322ccf8bcf3607cde1")
val prepareFaceModel = prepareModel("prepareFaceModel", "face_landmarker",
    "64184e229b263107bc2b804c6625db1341ff2bb731874b0bcc2fe6544e0bc9ff")
tasks.named("preBuild").configure { dependsOn(prepareHandModel, prepareFaceModel, prepareLicense) }

dependencies {
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-ktx:1.10.1")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    val cameraX = "1.4.2"
    implementation("androidx.camera:camera-core:$cameraX")
    implementation("androidx.camera:camera-camera2:$cameraX")
    implementation("androidx.camera:camera-lifecycle:$cameraX")
    implementation("androidx.camera:camera-view:$cameraX")
    // 0.10.21 has 4 KiB ELF alignment and cannot load on Android 15 with 16 KiB pages.
    implementation("com.google.mediapipe:tasks-vision:0.10.26.1")
    testImplementation("junit:junit:4.13.2")
}
