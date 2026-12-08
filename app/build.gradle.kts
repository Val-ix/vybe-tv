import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// Release signing is optional: put a keystore.properties next to settings.gradle.kts
// (storeFile=, password=, alias=) to sign with your own key, otherwise the debug key is used.
val keyFile = rootProject.file("keystore.properties")
val keyProps = Properties().apply { if (keyFile.exists()) keyFile.inputStream().use { load(it) } }

android {
    namespace = "io.github.valix.vybe"
    compileSdk = 35
    defaultConfig {
        applicationId = "io.github.valix.vybe"
        minSdk = 28
        targetSdk = 34
        versionCode = 30
        versionName = "2.6.2"
    }
    buildFeatures { buildConfig = true }
    signingConfigs {
        if (keyFile.exists()) create("release") {
            storeFile = file(keyProps.getProperty("storeFile"))
            storePassword = keyProps.getProperty("password")
            keyAlias = keyProps.getProperty("alias")
            keyPassword = keyProps.getProperty("password")
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17"; freeCompilerArgs += listOf("-opt-in=androidx.media3.common.util.UnstableApi") }
    lint { checkReleaseBuilds = false }
    testOptions { unitTests.isReturnDefaultValues = true }
}

dependencies {
    val m3 = "1.8.0"
    implementation("androidx.media3:media3-exoplayer:$m3")
    implementation("androidx.media3:media3-exoplayer-hls:$m3")
    implementation("androidx.media3:media3-ui:$m3")
    implementation("com.google.zxing:core:3.5.3")
    testImplementation("junit:junit:4.13.2")
}
