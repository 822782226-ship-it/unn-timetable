plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// 固定签名：keystore 以 Base64 文本存放在 signing.keystore.b64，
// 构建时解码使用。保证 GitHub Actions 每次打包签名一致，
// 应用内更新可直接覆盖安装，不再出现签名冲突。
val signingKeystore = layout.buildDirectory.file("signing.p12").get().asFile
signingKeystore.parentFile.mkdirs()
signingKeystore.writeBytes(
    java.util.Base64.getMimeDecoder().decode(file("signing.keystore.b64").readText())
)

android {
    namespace = "cn.unn.timetable"
    compileSdk = 34

    defaultConfig {
        applicationId = "cn.unn.timetable"
        minSdk = 24
        targetSdk = 34
        versionCode = 7
        versionName = "1.4.1"
    }

    signingConfigs {
        create("fixed") {
            storeFile = signingKeystore
            storePassword = "unn-timetable-2026"
            keyAlias = "unn"
            keyPassword = "unn-timetable-2026"
            storeType = "PKCS12"
            enableV1Signing = true
            enableV2Signing = true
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
}
