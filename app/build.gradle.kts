plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.kimsh5725.studyreward"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.kimsh5725.studyreward"
        minSdk = 26
        targetSdk = 35
        // Release tag convention: v<versionName>+<versionCode> (docs/RELEASE.md).
        // Bump both for every distributed build; the in-app updater compares
        // versionCode only.
        versionCode = 4
        versionName = "0.4.0"
    }

    // Release signing key lives outside the repository (DESIGN.md). CI
    // provides it through environment variables; without them the release
    // build stays unsigned and must not be distributed.
    val keystorePath = System.getenv("STUDY_KEYSTORE_PATH")
    signingConfigs {
        if (!keystorePath.isNullOrBlank()) {
            create("release") {
                storeFile = file(keystorePath)
                storePassword = System.getenv("STUDY_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("STUDY_KEY_ALIAS")
                keyPassword = System.getenv("STUDY_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfigs.findByName("release")?.let { signingConfig = it }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    testImplementation("junit:junit:4.13.2")
}
