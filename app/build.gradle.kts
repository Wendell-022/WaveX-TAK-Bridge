plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "org.wavextak.bridge"
    compileSdk = 35

    defaultConfig {
        applicationId = "org.wavextak.bridge"
        minSdk = 26
        targetSdk = 34
        versionCode = 1
        versionName = "0.1"
    }
    // One fixed key for every published build, so a new APK installs over the old one. The key lives in the
    // repository's Actions secrets (SIGNING_KEYSTORE_B64, SIGNING_PASSWORD), never in the code. Without them
    // (a fork, or a build on your own PC) Gradle signs with its usual per-machine debug key.
    val keystore = System.getenv("SIGNING_KEYSTORE_FILE")
    signingConfigs {
        if (keystore != null) create("shared") {
            storeFile = file(keystore)
            storePassword = System.getenv("SIGNING_PASSWORD")
            keyAlias = "bridge"
            keyPassword = System.getenv("SIGNING_PASSWORD")
        }
    }
    buildTypes {
        getByName("debug") { if (keystore != null) signingConfig = signingConfigs.getByName("shared") }
        getByName("release") { isMinifyEnabled = false }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    testImplementation("junit:junit:4.13.2")
}
