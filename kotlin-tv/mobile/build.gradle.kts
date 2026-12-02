// SPDX-License-Identifier: GPL-3.0-only
plugins {
    id("com.android.application")
    kotlin("android")
}

android {
    // Shared native classes refer to the upstream R and BuildConfig namespace.
    namespace = "com.hongguotv.nativeapp"
    compileSdk = 36
    buildToolsVersion = "36.0.0"
    defaultConfig {
        applicationId = "com.hongguotv.mobile"
        minSdk = 23
        testInstrumentationRunner = "com.hongguotv.nativeapp.GridScrollRegression"
        targetSdk = 36
        versionCode = 25
        versionName = "0.1.24"
        buildConfigField("boolean", "LEGACY_AUDIO", "false")
        manifestPlaceholders["appLabel"] = "闪点视频"
    }
    sourceSets {
        getByName("main") {
            java.srcDirs("src/main/kotlin", "../app/src/main/kotlin")
            res.srcDirs("src/main/res", "../app/src/main/res")
            assets.srcDirs("../app/src/main/assets")
        }
    }
    buildFeatures { buildConfig = true }
    signingConfigs {
        getByName("debug") {
            // Keep preview upgrades compatible across local execution accounts.
            val localStore = file("debug.keystore")
            if (localStore.isFile) storeFile = localStore
        }
    }
    buildTypes {
        getByName("debug") { versionNameSuffix = "-preview" }
        getByName("release") {
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "../app/proguard-rules.pro")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
        isCoreLibraryDesugaringEnabled = true
    }
    kotlinOptions { jvmTarget = "17" }
    packaging { resources.excludes += setOf("META-INF/versions/**", "META-INF/*.kotlin_module") }
}

dependencies {
    // Reuse the runtime's cached AndroidX versions for the native regression runner.
    androidTestImplementation("androidx.collection:collection:1.2.0")
    androidTestImplementation("androidx.annotation:annotation:1.6.0")
    implementation(project(":core")) { exclude(group = "org.json") }
    implementation("androidx.core:core:1.8.0")
    implementation("androidx.recyclerview:recyclerview:1.3.0")
    implementation("com.google.zxing:core:3.5.3")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("androidx.media3:media3-exoplayer:1.8.0")
    implementation("androidx.media3:media3-exoplayer-hls:1.8.0")
    implementation("androidx.media3:media3-ui:1.8.0")
    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs_nio:2.1.5")
}
