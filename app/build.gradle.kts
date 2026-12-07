import java.util.Properties

plugins {
    id("com.android.application")
}

// Chave de assinatura fica fora do projeto (~/.android/keystores), nunca junto do código.
val signing = Properties().apply {
    val file = File(System.getProperty("user.home"), ".android/keystores/island.properties")
    if (file.exists()) file.inputStream().use(::load)
}

android {
    namespace = "dev.caionazario.island"
    compileSdk = 36

    defaultConfig {
        applicationId = "dev.caionazario.island"
        minSdk = 30
        targetSdk = 36
        versionCode = 2
        versionName = "0.2.0"
    }

    signingConfigs {
        create("release") {
            if (signing.isNotEmpty()) {
                storeFile = file(signing.getProperty("storeFile"))
                storePassword = signing.getProperty("storePassword")
                keyAlias = signing.getProperty("keyAlias")
                keyPassword = signing.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            signingConfig = signingConfigs.getByName("release")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
