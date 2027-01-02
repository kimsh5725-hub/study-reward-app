plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// google-services.json is injected from GitHub Secrets at build time and
// never committed (docs/FIREBASE.md). Apply the plugin only when the file
// is present so plain CI / local builds without the secret still compile;
// at runtime FirebaseSync detects the missing config and keeps the local
// queue untouched instead of crashing.
if (file("google-services.json").exists()) {
    apply(plugin = "com.google.gms.google-services")
}

android {
    namespace = "com.kimsh5725.studyreward"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.kimsh5725.studyreward"
        minSdk = 26
        targetSdk = 35
        // Naver Map key ID is injected by CI from the
        // NAVER_MAP_KEY_ID secret; never commit the value. Builds
        // without it compile and the location tab explains the
        // missing map instead of crashing.
        val naverMapKeyId = System.getenv("NAVER_MAP_KEY_ID").orEmpty()
        buildConfigField("String", "NAVER_MAP_KEY_ID", "\"$naverMapKeyId\"")
        manifestPlaceholders["naverMapKeyId"] = naverMapKeyId
        // APK size (2026-12-27 user choice): the Naver Map SDK ships
        // native .so files for four ABIs and they were ~90% of the
        // ~105MB APK. Family devices are all 64-bit ARM, so package
        // arm64-v8a only; 32-bit ARM and x86/x86_64 devices (incl.
        // emulators) can no longer install this build. Korean
        // resources only for the same reason (library locales).
        ndk {
            abiFilters += "arm64-v8a"
        }
        resConfigs("ko")
        // Release tag convention: v<versionName>+<versionCode> (docs/RELEASE.md).
        // Bump both for every distributed build; the in-app updater compares
        // versionCode only.
        versionCode = 236
        versionName = "0.10.226"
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
    // APK download size (2026-12-27 user choice, option 1): compress
    // native .so libraries inside the APK instead of storing them
    // uncompressed for direct mmap. The Naver Map SDK .so dominates
    // the APK, so this shrinks the download; the libraries are
    // extracted at install time instead (slightly more device
    // storage, same runtime behaviour).
    packaging {
        jniLibs {
            useLegacyPackaging = true
        }
    }
    buildFeatures {
        buildConfig = true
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
    // Firebase BoM pins Auth/Firestore to a matched set. No Analytics:
    // the project was created with analytics off (docs/FIREBASE.md).
    implementation(platform("com.google.firebase:firebase-bom:33.7.0"))
    implementation("com.google.firebase:firebase-auth")
    implementation("com.google.firebase:firebase-firestore")
    // RTDB hint signal only (v0.10.215); Firestore stays SSOT.
    implementation("com.google.firebase:firebase-database")
    implementation("androidx.core:core:1.13.1")
    // Naver Map Android SDK (위치 MVP 1단계); repository in settings.
    implementation("com.naver.maps:map-sdk:3.24.1")
    testImplementation("junit:junit:4.13.2")
    // Real org.json for unit tests: the android.jar stub throws,
    // so ProblemPackLoader parsing cannot be tested without it.
    testImplementation("org.json:json:20240303")
}

// 단언 본문(문항 id 목록 등)이 CI 로그에 보이게 한다(2027-01-02, #373 진단).
tasks.withType<Test> {
    testLogging {
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    }
}
