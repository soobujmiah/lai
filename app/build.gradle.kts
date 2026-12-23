plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

val releaseStoreFile = System.getenv("LAI_KEYSTORE_FILE")
val releaseStorePassword = System.getenv("LAI_KEYSTORE_PASSWORD")
val releaseKeyAlias = System.getenv("LAI_KEY_ALIAS")
val releaseKeyPassword = System.getenv("LAI_KEY_PASSWORD")
val hasReleaseSigning = listOf(
    releaseStoreFile,
    releaseStorePassword,
    releaseKeyAlias,
    releaseKeyPassword,
).all { !it.isNullOrBlank() }
// True only when CI decoded the production ANDROID_KEYSTORE_* secrets (v* tags). Non-tag
// builds use a deterministic TEST keystore derived in CI (scripts/ci/generate_test_keystore.py)
// so every release build shares one certificate and installs over the previous version — those
// are explicitly NOT production-signed.
val isProductionSigning = System.getenv("LAI_SIGNING_PRODUCTION") == "true"

android {
    namespace = "dev.lai.runtime"
    compileSdk = 38

    defaultConfig {
        applicationId = "dev.lai.runtime"
        minSdk = 28
        targetSdk = 36
        versionCode = (providers.gradleProperty("lai.versionCode").orNull ?: "1").toInt()
        versionName = providers.gradleProperty("lai.versionName").orNull ?: "1.1.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        vectorDrawables.useSupportLibrary = true
        buildConfigField("boolean", "PRODUCTION_SIGNED", (hasReleaseSigning && isProductionSigning).toString())
        // Accelerators that have passed physical-device qualification (device-results evidence),
        // comma-separated. Defaults to empty — no accelerator is ever selected by the scheduler
        // without DEVICE_VALIDATED evidence, so GPU remains disabled until on-device validation.
        // Enable with: -Plai.validatedAccelerators=llama-vulkan
        buildConfigField(
            "String",
            "VALIDATED_ACCELERATORS",
            "\"${providers.gradleProperty("lai.validatedAccelerators").orNull?.trim().orEmpty()}\"",
        )
    }

    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                storeFile = file(requireNotNull(releaseStoreFile))
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
                enableV1Signing = true
                enableV2Signing = true
                enableV3Signing = true
                enableV4Signing = true
            }
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
            isMinifyEnabled = false
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = if (hasReleaseSigning) {
                signingConfigs.getByName("release")
            } else {
                signingConfigs.getByName("debug")
            }
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    // AGP 9.3 provides Kotlin via its built-in integration; kotlinOptions is removed.
    // JVM target is inferred from compileOptions (17) and the bundled Kotlin toolchain.
    packaging {
        resources.excludes += setOf(
            "META-INF/AL2.0",
            "META-INF/LGPL2.1",
            "META-INF/LICENSE.md",
            "META-INF/NOTICE.md",
        )
        // The experimental OpenCL build links against a CI-built shared ABI
        // stub, but Android must load the device's real vendor libOpenCL.so
        // through the manifest bridge. Never ship the stub inside the APK.
        jniLibs.excludes += "**/libOpenCL.so"
        // Hexagon DSP-side skel discovery (docs/device-results/
        // 2026-09-03-redmi-turbo-4-pro-hexagon-session-open-diagnosis.md): the DSP-side loader
        // needs a real file on disk for libggml-htp-v*.so, which this app's default packaging
        // (native libs loaded straight out of the APK, never extracted) never provides. AGP
        // requires this Gradle-DSL setting rather than the AndroidManifest.xml
        // android:extractNativeLibs attribute, which it now rejects outright.
        jniLibs.useLegacyPackaging = true
    }
    testOptions { unitTests.isIncludeAndroidResources = true }
}

dependencies {
    implementation(project(":core:contracts"))
    implementation(project(":core:policy"))
    implementation(project(":core:scheduler"))
    implementation(project(":core:model"))
    implementation(project(":plugins:api"))
    implementation(project(":platform:download"))
    implementation(project(":platform:audit"))
    implementation(project(":platform:history"))
    implementation(project(":platform:device"))
    implementation(project(":platform:accessibility"))
    implementation(project(":platform:workspace"))
    implementation(project(":platform:shizuku"))
    implementation(project(":runtime:llama"))
    implementation(project(":runtime:ocr"))
    implementation(project(":runtime:orchestrator"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.datastore.preferences)

    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.foundation)
    implementation(libs.compose.material3)
    implementation(libs.compose.material.icons.extended)
    implementation(libs.compose.ui.tooling.preview)
    debugImplementation(libs.compose.ui.tooling)

    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)
    testImplementation(libs.junit)
}
