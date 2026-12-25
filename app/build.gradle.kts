plugins {
    // Kotlin support is built into the Android plugin
    id("com.android.application")
}

android {
    namespace = "com.airyl77.planetarium"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.airyl77.planetarium"
        minSdk = 31
        targetSdk = 37 // Android 17
        versionCode = 1
        versionName = "1.0"
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
        unitTests.all { it.maxParallelForks = 2 }
    }
}

dependencies {
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.18.1")
}
