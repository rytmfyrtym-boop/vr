plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.mrcardboard.hub"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.mrcardboard.app"
        minSdk = 26
        targetSdk = 34
        versionCode = 3
        versionName = "0.3-alpha"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    androidResources {
        noCompress += "task"
    }
}

dependencies {
    implementation(project(":core"))
}
