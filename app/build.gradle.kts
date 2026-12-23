import java.util.Base64

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// 固定签名：keystore 以 Base64 文本存放在 signing.keystore.b64，
// 构建时解码使用。保证 GitHub Actions 每次打包签名一致，
// 应用内更新可直接覆盖安装，不再出现签名冲突。
val signingKeystore = file("signing.jks")
signingKeystore.writeBytes(
    Base64.getMimeDecoder().decode(file("signing.keystore.b64").readText())
)

android {
    namespace = "cn.unn.timetable"
    compileSdk = 34

    defaultConfig {
        applicationId = "cn.unn.timetable"
        minSdk = 24
        targetSdk = 34
        versionCode = 29
        versionName = "1.7.1"
    }

    signingConfigs {
        create("fixed") {
            storeFile = signingKeystore
            storePassword = "unn-timetable-2026"
            keyAlias = "unn"
            keyPassword = "unn-timetable-2026"
            storeType = "JKS"
        }
    }

    buildTypes {
        release {
            signingConfig = signingConfigs.getByName("fixed")
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
        debug {
            signingConfig = signingConfigs.getByName("fixed")
            isMinifyEnabled = false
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
    implementation("org.jetbrains.kotlin:kotlin-stdlib:1.9.24")
    implementation("com.google.zxing:core:3.5.3") // 身份码条形码/二维码生成
}
