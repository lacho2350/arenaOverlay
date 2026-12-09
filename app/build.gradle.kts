plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.arenaoverlay"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.arenaoverlay"
        minSdk = 26
        targetSdk = 34
        val build = System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 1
        versionCode = build
        versionName = "build $build"
    }

    // Fixed debug key so every CI build can be installed over the previous one
    signingConfigs {
        getByName("debug") {
            storeFile = file("debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    testOptions {
        unitTests.all { it.testLogging { showStandardStreams = true } }
    }
}

dependencies {
    // On-device text recognition (model is bundled, works offline)
    implementation("com.google.mlkit:text-recognition:16.0.1")
    // HTML parsing for the HearthArena tier list page
    implementation("org.jsoup:jsoup:1.17.2")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303") // real org.json for JVM tests
}
