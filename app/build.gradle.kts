plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.huawei.freeclip.popup"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.huawei.freeclip.popup"
        minSdk = 28
        targetSdk = 35
        versionCode = 32
        versionName = "6.1"
    }

    buildFeatures {
        // 主页需要读取 BuildConfig.VERSION_NAME 显示版本号
        buildConfig = true
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            isShrinkResources = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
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
    compileOnly("de.robv.android.xposed:api:82")
}
