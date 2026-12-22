plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "dev.andikuneiocontroll"
    compileSdk = 35

    defaultConfig {
        applicationId = "dev.andikuneiocontroll"
        minSdk = 23
        targetSdk = 34
        // Setiap build CI memakai nomor run agar APK rilis dapat di-update lewat Android Package Installer.
        versionCode = System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 4
        versionName = "V1.00.004"

        vectorDrawables {
            useSupportLibrary = true
        }

    }

    // Sediakan APK terpisah untuk setiap arsitektur TV yang didukung.
    // APK hasil split lebih kecil dan hanya memuat native library ABI terkait.
    splits {
        abi {
            isEnable = true
            reset()
            include("arm64-v8a", "armeabi-v7a")
            isUniversalApk = false
        }
    }

    signingConfigs {
        create("debugConfig") {
            storeFile = rootProject.file(providers.gradleProperty("signing.storeFile").get())
            storePassword = providers.gradleProperty("signing.storePassword").get()
            keyAlias = providers.gradleProperty("signing.keyAlias").get()
            keyPassword = providers.gradleProperty("signing.keyPassword").get()
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            signingConfig = signingConfigs.getByName("debugConfig")
        }
        debug {
            signingConfig = signingConfigs.getByName("debugConfig")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
            excludes += "/META-INF/INDEX.LIST"
            excludes += "/META-INF/DEPENDENCIES"
            excludes += "/META-INF/LICENSE"
            excludes += "/META-INF/LICENSE.txt"
            excludes += "/META-INF/license.txt"
            excludes += "/META-INF/NOTICE"
            excludes += "/META-INF/NOTICE.txt"
            excludes += "/META-INF/notice.txt"
            excludes += "/META-INF/ASL2.0"
            excludes += "/META-INF/*.kotlin_module"
            excludes += "/META-INF/io.netty.versions.properties"
            excludes += "/META-INF/versions/**"
        }
    }
}

configurations.all {
    exclude(group = "org.bouncycastle", module = "bcprov-jdk15to18")
}

// Conscrypt Android harus tetap masuk APK, tetapi native JNI Android tidak tersedia
// pada JVM host Robolectric. Keluarkan hanya dari runtime unit test JVM.
configurations.configureEach {
    if (name.endsWith("UnitTestRuntimeClasspath")) {
        exclude(group = "org.conscrypt", module = "conscrypt-android")
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.haze)
    implementation(libs.androidx.activity.compose)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.ui)
    implementation(libs.androidx.ui.graphics)
    implementation(libs.androidx.ui.tooling.preview)
    implementation(libs.androidx.material3)
    implementation(libs.androidx.material.icons.extended)
    implementation(libs.androidx.navigation.compose)
    debugImplementation(libs.androidx.ui.tooling)

    implementation(libs.kotlinx.coroutines.android)

    // Ktor dipertahankan untuk Wi-Fi file server.
    implementation(libs.ktor.server.core)
    implementation(libs.ktor.server.netty)
    implementation(libs.ktor.server.content.negotiation)
    implementation(libs.ktor.serialization.kotlinx.json)

    implementation(libs.androidx.media3.exoplayer)
    implementation(libs.androidx.media3.ui)
    implementation(libs.coil.compose)
    implementation(libs.androidx.documentfile)
    implementation(libs.accompanist.permissions)

    implementation(libs.jmdns)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.libadb.android)
    // TLS provider yang juga dipakai implementasi asli Aura untuk koneksi ADB Wireless.
    implementation(libs.conscrypt.android)
    implementation(libs.bcprov.jdk18on)
    implementation(libs.bcpkix.jdk18on)

    testImplementation(libs.junit)
    testImplementation(libs.androidx.junit)
    testImplementation(libs.androidx.core)
    testImplementation(libs.robolectric)
}
