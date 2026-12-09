plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val envKeystorePath = System.getenv("KEYSTORE_PATH")
val resolvedKeystore = if (!envKeystorePath.isNullOrBlank()) {
    file(envKeystorePath)
} else {
    rootProject.file("debug.keystore")
}
val resolvedStorePass = System.getenv("KEYSTORE_PASS") ?: "android"
val resolvedKeyAlias = System.getenv("KEY_ALIAS") ?: "hzlock"
val resolvedKeyPass = System.getenv("KEY_PASS") ?: "android"

android {
    namespace = "com.hzlock.coloros"
    compileSdk = 35
    ndkVersion = "27.3.13750724"

    buildFeatures {
        buildConfig = true
    }

    defaultConfig {
        applicationId = "com.hzlock.coloros"
        minSdk = 28
        targetSdk = 35
        versionCode = 10
        versionName = "2.0.0"
    }

    signingConfigs {
        create("smoothnya") {
            storeFile = resolvedKeystore
            storePassword = resolvedStorePass
            keyAlias = resolvedKeyAlias
            keyPassword = resolvedKeyPass
            enableV1Signing = true
            enableV2Signing = true
            enableV3Signing = true
        }
    }

    buildTypes {
        debug {
            signingConfig = signingConfigs.getByName("smoothnya")
        }
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("smoothnya")
        }
    }

    sourceSets {
        getByName("main") {
            manifest.srcFile("../AndroidManifest.xml")
            java.srcDirs("../src", "src/main/java")
            res.srcDirs("../res", "src/main/res")
            assets.srcDirs("src/main/assets")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    lint {
        abortOnError = false
        checkReleaseBuilds = false
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

dependencies {
    implementation(project(":core"))
    implementation(project(":native-gfx"))
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
    testImplementation("org.mockito:mockito-core:5.14.2")
}
