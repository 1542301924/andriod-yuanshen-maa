plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.maa.genshin"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.maa.genshin"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "0.1.0"
    }

    // OpenCV 与 ONNX Runtime 的原生库很大，按 ABI 拆包，安装时只装用得上的那份
    splits {
        abi {
            isEnable = true
            reset()
            include("arm64-v8a", "armeabi-v7a")
            isUniversalApk = true
        }
    }

    signingConfigs {
        create("release") {
            storeFile = file("maa-genshin.jks")
            storePassword = "maagenshin"
            keyAlias = "maagenshin"
            keyPassword = "maagenshin"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            isShrinkResources = false
            signingConfig = signingConfigs.getByName("release")
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
        debug {
            applicationIdSuffix = ".debug"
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
        // 模板图不压缩，保证像素完全一致
        noCompress += listOf("png")
    }

    packaging {
        resources.excludes += setOf("/META-INF/{AL2.0,LGPL2.1}", "META-INF/DEPENDENCIES")
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")
    implementation("androidx.constraintlayout:constraintlayout:2.1.4")
    implementation("androidx.lifecycle:lifecycle-service:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")

    // Shizuku：拿到 shell 权限后可执行 screencap / input
    implementation("dev.rikka.shizuku:api:13.1.5")
    implementation("dev.rikka.shizuku:provider:13.1.5")
    // AIDL：newProcess 在 13.x 已改为 private，只能通过 IShizukuService 调用
    implementation("dev.rikka.shizuku:aidl:13.1.5")

    // 图像识别
    implementation("org.opencv:opencv:4.10.0")

    // OCR
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.17.1")
}
