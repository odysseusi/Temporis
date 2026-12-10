import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
}

// APK 文件名统一带 Mobile 标识 + 构建时间（yyyyMMdd-HHmm），与 TV 端命名一致
base {
    archivesName.set("Temporis-Mobile-" + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmm")))
}

android {
    namespace = "com.temporis.mobile"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.temporis.mobile"
        minSdk = 23
        targetSdk = 35
        versionCode = 10
        versionName = "v0.4.3"
    }

    signingConfigs {
        create("temporis") {
            storeFile = file("../keys/temporis.jks")
            // P7：去掉硬编码口令兜底；缺环境变量时回落 debug 签名，
            // CI 的签名指纹校验会拦截 debug 包，正式发布必须提供环境变量。
            storePassword = System.getenv("TEMPORIS_STORE_PWD") ?: ""
            keyAlias = "temporis"
            keyPassword = System.getenv("TEMPORIS_KEY_PWD") ?: ""
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = if (System.getenv("TEMPORIS_STORE_PWD") != null) {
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

    /* 复用 TV 模块已验证的 data/domain 层（ApiClient/DTO/EffectiveTracker/PageDwellTracker/Prefs），
       不复制文件，单一事实来源 */
    sourceSets {
        getByName("main") {
            java.srcDirs("../app/src/main/java/com/temporis/tv/data")
            java.srcDirs("../app/src/main/java/com/temporis/tv/domain")
            java.srcDirs("../app/src/main/java/com/temporis/tv/auth")
        }
    }
}

dependencies {
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.material3)
    implementation("androidx.compose.material:material-icons-extended")
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.media3.exoplayer)
    implementation(libs.androidx.media3.ui)
    implementation(libs.coil.compose)
    implementation(libs.okhttp)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.android)
}
