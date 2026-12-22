import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
}

android {
    namespace = "io.konnecttv.glowlauncher"
    compileSdk = 35

    defaultConfig {
        applicationId = "io.konnecttv.glowlauncher"
        minSdk = 21
        targetSdk = 34
        versionCode = 1
        versionName = "1.0"
    }

    signingConfigs {
        create("stable") {
            storeFile = rootProject.file(providers.gradleProperty("signing.storeFile").get())
            storePassword = providers.gradleProperty("signing.storePassword").get()
            keyAlias = providers.gradleProperty("signing.keyAlias").get()
            keyPassword = providers.gradleProperty("signing.keyPassword").get()
        }
    }

    buildTypes {
        release {
            signingConfig = signingConfigs.getByName("stable")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    lint { abortOnError = false }
}

kotlin {
    compilerOptions { jvmTarget = JvmTarget.JVM_17 }
}
