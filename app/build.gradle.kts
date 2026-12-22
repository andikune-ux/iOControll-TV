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
        versionCode = 4
        versionName = "V1.00.004"

        vectorDrawables {
            useSupportLibrary = true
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
            isMinifyEnabled = false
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
    }

    // Robolectric must receive the compiled Android resources in local unit tests.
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
            // BouncyCastle Multi-Release JAR (bcprov/bcpkix/bcutil)
            excludes += "/META-INF/versions/**"
        }
    }
}

// ==========================================================
// FIX DUPLICATE BOUNCY CASTLE
// ==========================================================
configurations.all {
    exclude(group = "org.bouncycastle", module = "bcprov-jdk15to18")
}


/** Bundles the standalone TV launcher inside iOControll so fallback installation works offline. */
abstract class BundleGlowlauncher : DefaultTask() {
    @get:InputDirectory abstract val apkDir: DirectoryProperty
    @get:OutputDirectory abstract val outDir: DirectoryProperty

    @TaskAction fun copy() {
        val apk = apkDir.asFileTree.matching { include("*.apk") }.singleFile
        val target = outDir.file("glowlauncher.apk").get().asFile
        target.parentFile.mkdirs()
        apk.copyTo(target, overwrite = true)
    }
}

val bundleGlowlauncher = tasks.register<BundleGlowlauncher>("bundleGlowlauncher") {
    dependsOn(":glowlauncher:assembleRelease")
    apkDir.set(rootProject.layout.projectDirectory.dir("glowlauncher/build/outputs/apk/release"))
}

androidComponents {
    onVariants { variant ->
        variant.sources.assets?.addGeneratedSourceDirectory(bundleGlowlauncher, BundleGlowlauncher::outDir)
    }
}

dependencies {
    // AndroidX Core
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.haze)
    implementation(libs.androidx.activity.compose)

    // Compose
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.ui)
    implementation(libs.androidx.ui.graphics)
    implementation(libs.androidx.ui.tooling.preview)
    implementation(libs.androidx.material3)
    implementation(libs.androidx.material.icons.extended)
    implementation(libs.androidx.navigation.compose)
    debugImplementation(libs.androidx.ui.tooling)

    // Coroutines
    implementation(libs.kotlinx.coroutines.android)

    // Ktor
    implementation(libs.ktor.server.core)
    implementation(libs.ktor.server.netty)
    implementation(libs.ktor.server.content.negotiation)
    implementation(libs.ktor.serialization.kotlinx.json)
    implementation(libs.ktor.client.core)
    implementation(libs.ktor.client.android)

    // Media3
    implementation(libs.androidx.media3.exoplayer)
    implementation(libs.androidx.media3.ui)

    // Coil
    implementation(libs.coil.compose)

    // DocumentFile
    implementation(libs.androidx.documentfile)

    // Accompanist
    implementation(libs.accompanist.permissions)

    // ==== REMOTE TV — CORE ====
    implementation(libs.jmdns)
    implementation(libs.androidx.datastore.preferences)

    // ==== REMOTE TV — PROTOKOL ====
    implementation(libs.libadb.android)
    implementation(libs.bcprov.jdk18on)
    implementation(libs.bcpkix.jdk18on)

    // ==== TESTING ====
    testImplementation(libs.junit)
    testImplementation(libs.androidx.junit)
    testImplementation(libs.androidx.core)
    testImplementation(libs.robolectric)
}
