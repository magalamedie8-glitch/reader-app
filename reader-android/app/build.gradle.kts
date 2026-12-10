plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// Each GitHub build gets a higher number (shown in the app), so you can see which version is installed.
val buildNumber = (project.findProperty("buildNumber") as String?)?.toIntOrNull() ?: 1

android {
    namespace = "com.reader.reader"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.reader.reader"
        minSdk = 26
        targetSdk = 35
        versionCode = buildNumber
        versionName = "1.0.$buildNumber"
        // "owner/repo", filled in by GitHub's build; empty on other builds (the update row is then hidden).
        resValue("string", "update_repo", System.getenv("GITHUB_REPOSITORY") ?: "")
    }

    // Release signing: reads the READER_* values from C:\Users\<you>\.gradle\gradle.properties
    signingConfigs {
        // One fixed key for test builds, so each new build installs over the previous one (testing only; the
        // Play Store release uses the READER_* key below).
        getByName("debug") {
            storeFile = file("reader-debug.keystore")
            storePassword = "readerdebug"
            keyAlias = "readerdebug"
            keyPassword = "readerdebug"
        }
        if (project.hasProperty("READER_STORE_FILE")) {
            create("release") {
                storeFile = file(project.property("READER_STORE_FILE") as String)
                storePassword = project.property("READER_STORE_PASSWORD") as String
                keyAlias = project.property("READER_KEY_ALIAS") as String
                keyPassword = project.property("READER_KEY_PASSWORD") as String
            }
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = false   // keep false: ML Kit can break when shrunk
            signingConfigs.findByName("release")?.let { signingConfig = it }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }

    // The web app lives in the sibling folder reader-web. Its files ARE the app's screens,
    // so there is one copy only: edit reader-web, rebuild, done.
    sourceSets["main"].assets.srcDir("../../reader-web")
}

dependencies {
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-ktx:1.9.3")
    implementation("androidx.webkit:webkit:1.12.1")
    implementation("com.google.mlkit:text-recognition:16.0.1")
}
