plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.quietframe.launcher"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.quietframe.launcher"
        // Android TV 9 and up (Sony BRAVIA sets on Android 9/10 are the main target).
        minSdk = 28
        targetSdk = 34
        versionCode = 2
        versionName = "2.0"
    }

    androidResources {
        // The art catalog is already gzip: store it as-is so it can be streamed.
        noCompress += "qfc"
    }

    // Official releases are signed in GitHub Actions with the project's release key, which sits
    // behind an approval step and never leaves GitHub (docs/RELEASING.md). Everywhere else there
    // is no such key, and builds are signed with the debug key of the machine that made them:
    // good for your own TV, but they can't replace an official install or anyone else's build.
    val officialKeystore: String? = System.getenv("QF_KEYSTORE_FILE")
    signingConfigs {
        if (officialKeystore != null) {
            create("official") {
                storeFile = file(officialKeystore)
                storePassword = System.getenv("QF_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("QF_KEY_ALIAS") ?: "quietframe"
                keyPassword = System.getenv("QF_KEYSTORE_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.findByName("official") ?: signingConfigs.getByName("debug")
        }
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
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
}

// The app itself uses no libraries: framework APIs + Kotlin stdlib only.
dependencies {
    testImplementation("junit:junit:4.13.2")
}
