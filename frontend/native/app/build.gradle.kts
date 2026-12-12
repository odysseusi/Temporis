import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
}

// APK 文件名统一带 TV 标识 + 构建时间（yyyyMMdd-HHmm），避免混淆、便于区分实验批次
base {
    archivesName.set("Temporis-TV-" + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmm")))
}

android {
    namespace = "com.temporis.tv"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.temporis.tv"
        minSdk = 23
        targetSdk = 35
        versionCode = 12
        versionName = "v0.4.5"
    }

    // 正式签名：复用 temporis.jks（密码仅用户保管，用环境变量传入，不落盘）
    // 提供 TEMPORIS_STORE_PWD / TEMPORIS_KEY_PWD 时自动走正式签名，否则回落 debug 签名保证可侧载
    signingConfigs {
        create("temporis") {
            storeFile = rootProject.file("keys/temporis.jks")
            storePassword = System.getenv("TEMPORIS_STORE_PWD") ?: ""
            keyAlias = "temporis"
            keyPassword = System.getenv("TEMPORIS_KEY_PWD") ?: ""
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = if (
                System.getenv("TEMPORIS_STORE_PWD") != null &&
                System.getenv("TEMPORIS_KEY_PWD") != null
            ) {
                signingConfigs.getByName("temporis")
            } else {
                signingConfigs.getByName("debug")
            }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    kotlinOptions { jvmTarget = "11" }
    buildFeatures { compose = true; buildConfig = true }
}

dependencies {
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.tv.material)
    implementation(libs.androidx.media3.exoplayer)
    implementation(libs.androidx.media3.ui)
    implementation(libs.coil.compose)
    implementation(libs.okhttp)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.android)
}
