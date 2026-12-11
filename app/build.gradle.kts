plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "io.github.blackmesacanteen.tangemunichainhelper"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "io.github.blackmesacanteen.tangemunichainhelper"
        minSdk = 26
        targetSdk = 37

        // Version from gradle.properties (can be overridden by CI)
        val versionCodeProp = project.findProperty("VERSION_CODE")?.toString()?.toIntOrNull() ?: 1
        val versionNameProp = project.findProperty("VERSION_NAME")?.toString() ?: "1.0.0"

        versionCode = versionCodeProp
        versionName = versionNameProp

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

    // Tangem SDK: a JitPack build of an upstream commit (see tangemSdk in libs.versions.toml)
    implementation(libs.tangem.sdk.android)
    implementation(libs.tangem.sdk.core)

    // web3j
    implementation(libs.web3j.core)
    implementation(libs.web3j.crypto)

    // Coroutines: 1.10.2, the version the Tangem SDK declares. Older SDK builds (3.9.2) called
    // FlowKt.asFlow(BroadcastChannel), removed in 1.9.0, and needed a strict 1.8.1; the current one
    // does not.
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.coroutines.core)

    // Logging
    implementation(libs.timber)

    testImplementation(libs.junit)
}
