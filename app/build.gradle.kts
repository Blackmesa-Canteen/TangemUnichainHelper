plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "com.example.tangemunichainhelper"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "com.example.tangemunichainhelper"
        minSdk = 26
        // compileSdk is 37, but targetSdk stays at 36 until the app has been tested with a card on
        // an Android 17 device: targeting 37 opts in to Android 17 behaviour changes, and the
        // Tangem SDK 3.9.2 NFC session predates them.
        targetSdk = 36

        // Version from gradle.properties (can be overridden by CI)
        val versionCodeProp = project.findProperty("VERSION_CODE")?.toString()?.toIntOrNull() ?: 1
        val versionNameProp = project.findProperty("VERSION_NAME")?.toString() ?: "1.0.0"

        versionCode = versionCodeProp
        versionName = versionNameProp

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        create("release") {
            // For CI: use environment variables
            // For local: use local.properties or keystore.properties
            val keystorePath = System.getenv("KEYSTORE_PATH")
                ?: project.findProperty("KEYSTORE_PATH")?.toString()
            val keystorePassword = System.getenv("KEYSTORE_PASSWORD")
                ?: project.findProperty("KEYSTORE_PASSWORD")?.toString()
            val keyAlias = System.getenv("KEY_ALIAS")
                ?: project.findProperty("KEY_ALIAS")?.toString()
            val keyPassword = System.getenv("KEY_PASSWORD")
                ?: project.findProperty("KEY_PASSWORD")?.toString()

            if (keystorePath != null && keystorePassword != null && keyAlias != null && keyPassword != null) {
                storeFile = file(keystorePath)
                storePassword = keystorePassword
                this.keyAlias = keyAlias
                this.keyPassword = keyPassword
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            // Use release signing config if available
            signingConfig = signingConfigs.findByName("release")?.takeIf { it.storeFile != null }
                ?: signingConfigs.getByName("debug")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    packaging {
        resources {
            excludes += setOf(
                "META-INF/INDEX.LIST",
                "META-INF/DEPENDENCIES",
                "META-INF/LICENSE",
                "META-INF/LICENSE.txt",
                "META-INF/license.txt",
                "META-INF/NOTICE",
                "META-INF/NOTICE.txt",
                "META-INF/notice.txt",
                "META-INF/FastDoubleParser-LICENSE",
                "META-INF/FastDoubleParser-NOTICE",
                "META-INF/io.netty.versions.properties",
                "META-INF/*.kotlin_module"
            )
        }
    }
}

dependencies {
    implementation(libs.material)

    // Compose (versions from the BOM)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.ktx)

    // Tangem SDK (3.9.2 adds support for newer card firmware curves)
    implementation(libs.tangem.sdk.android)
    implementation(libs.tangem.sdk.core)

    // web3j
    implementation(libs.web3j.core)
    implementation(libs.web3j.crypto)

    // Coroutines: held at 1.8.1 with a strict version (see "coroutines" in libs.versions.toml).
    // Tangem SDK 3.9.2 (core-3.9.2.jar, CardSession$start$2/3/4, i.e. every scanCard/sign session)
    // calls kotlinx.coroutines.flow.FlowKt.asFlow(BroadcastChannel). kotlinx-coroutines-core-jvm
    // 1.8.1 still has that method; 1.9.0 removed it, so with >= 1.9.0 the app builds but throws
    // NoSuchMethodError on the first card tap. 1.8.1 is what the released app has been resolving
    // all along (the old 1.6.4 declaration was silently raised by AndroidX). The strict version
    // makes Gradle fail resolution if any dependency (e.g. Compose >= 1.10, Lifecycle >= 2.10,
    // Activity >= 1.12, Core >= 1.18) needs >= 1.9.0. Lift it only together with a Tangem SDK
    // release that no longer references BroadcastChannel.
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.coroutines.core)

    // Logging
    implementation(libs.timber)

    testImplementation(libs.junit)
    androidTestImplementation(libs.androidx.junit)
}
