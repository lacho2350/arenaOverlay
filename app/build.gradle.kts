import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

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
        // Which build this is, shown on the app's first line: number, commit and time
        // ("build 67 · 4dc1c5f · 2026-12-11 15:20 UTC"); "build 1 · dev" outside CI.
        val sha = System.getenv("GITHUB_SHA")?.take(7) ?: "dev"
        val at = if (System.getenv("GITHUB_SHA") == null) "" else " · " +
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm 'UTC'").format(ZonedDateTime.now(ZoneOffset.UTC))
        versionName = "build $build · $sha$at"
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
