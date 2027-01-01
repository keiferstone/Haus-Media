import java.security.MessageDigest

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ktlint)
}

ktlint {
    android.set(true)
}

val localBuild = rootProject.file("../.build")
val uploadStore = providers.environmentVariable("HAUS_UPLOAD_STORE").orNull
val uploadPassword = providers.environmentVariable("HAUS_UPLOAD_PASSWORD").orNull

android {
    namespace = "haus.media"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.keiferstone.hausmedia"
        minSdk = 26
        targetSdk = 36
        versionCode =
            providers
                .environmentVariable("PLAY_VERSION_CODE")
                .orElse("9")
                .get()
                .toInt()
        versionName = "1.1.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildFeatures { compose = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    packaging { jniLibs.useLegacyPackaging = false }

    signingConfigs {
        if (!uploadStore.isNullOrBlank()) {
            create("upload") {
                storeFile = rootProject.file(uploadStore)
                storePassword = uploadPassword
                keyAlias = "upload"
                keyPassword = uploadPassword
            }
        }
        val debugKey = localBuild.resolve("debug.jks")
        if (debugKey.isFile) {
            getByName("debug") {
                val password = localBuild.resolve("debug-password.local").readText().trim()
                storeFile = debugKey
                storePassword = password
                keyAlias = "haus"
                keyPassword = password
            }
        }
    }

    buildTypes {
        debug { applicationIdSuffix = ".debug" }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            signingConfig = signingConfigs.findByName("upload")
        }
    }
}

dependencies {
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.foundation)
    implementation(libs.compose.material3)
    implementation(libs.tv.material)
    implementation(libs.activity.compose)
    implementation(libs.lifecycle.runtime.compose)
    implementation(libs.lifecycle.viewmodel.compose)
    implementation(libs.navigation.compose)
    implementation(libs.coroutines.android)
    implementation(libs.work.runtime)

    testImplementation(libs.junit)
    androidTestImplementation(platform(libs.compose.bom))
    androidTestImplementation(libs.compose.test.junit4)
    androidTestImplementation(libs.androidx.test.runner)
    debugImplementation(libs.compose.test.manifest)

    val archive = localBuild.resolve("vlc.aar")
    if (gradle.startParameter.isOffline && archive.isFile) {
        // This local archive is pinned to the catalog's LibVLC 3.7.8 release.
        val digest = MessageDigest.getInstance("SHA-256")
        archive.inputStream().use { input ->
            val buffer = ByteArray(65536)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        val checksum = digest.digest().joinToString("") { "%02x".format(it) }
        check(checksum == "ee3392ee90b8dc36bee683191aed1c77a250e8329b8688630d05f8f9486ed726") {
            "Unexpected LibVLC archive checksum"
        }
        implementation(files(archive))
    } else {
        implementation(libs.libvlc) { isTransitive = false }
    }
}
