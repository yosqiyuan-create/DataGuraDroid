import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// バージョンはここだけで管理する（versionCode は毎回 1 ずつ増やす）
val appVersionName = "1.0.0"
val appVersionCode = 1

// 署名：固定キーストア signing/dataguradroid.keystore（リポジトリには入れない）。
// 合言葉は signing/keystore.properties（storePassword / keyPassword / keyAlias）か、環境変数 DATAGURA_KS_PASS で渡す。
val ksFile = rootProject.file("signing/dataguradroid.keystore")
val ksProps = Properties().apply {
    val f = rootProject.file("signing/keystore.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}
val ksPass: String? = ksProps.getProperty("storePassword") ?: System.getenv("DATAGURA_KS_PASS")

android {
    namespace = "jp.urushihara.datagura"
    compileSdk = 35

    defaultConfig {
        applicationId = "jp.urushihara.datagura"
        minSdk = 26
        targetSdk = 35
        versionCode = appVersionCode
        versionName = appVersionName
    }

    signingConfigs {
        create("fixed") {
            storeFile = ksFile
            storePassword = ksPass
            keyAlias = ksProps.getProperty("keyAlias") ?: "dataguradroid"
            keyPassword = ksProps.getProperty("keyPassword") ?: ksPass
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            // 鍵が無い時は署名しない（別の鍵で署名すると上書き更新できず、データが消えるため）
            if (ksFile.exists() && ksPass != null) signingConfig = signingConfigs.getByName("fixed")
        }
        debug {
            if (ksFile.exists() && ksPass != null) signingConfig = signingConfigs.getByName("fixed")
        }
    }

    sourceSets {
        // 解析・取り込みの本体は core/（パソコンでも gradle -p core test で確かめられる）
        getByName("main").java.srcDir("../core/src/main/kotlin")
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

// 外部ライブラリは使わない（org.json と SQLite は Android に最初から入っている）
dependencies {
}
