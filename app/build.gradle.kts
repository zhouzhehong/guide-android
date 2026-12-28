plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

val guideKeystorePath = providers.environmentVariable("GUIDE_RELEASE_KEYSTORE_PATH").orNull
val guideStorePassword = providers.environmentVariable("GUIDE_RELEASE_STORE_PASSWORD").orNull
val guideKeyAlias = providers.environmentVariable("GUIDE_RELEASE_KEY_ALIAS").orNull
val guideKeyPassword = providers.environmentVariable("GUIDE_RELEASE_KEY_PASSWORD").orNull
val guideSigningReady = listOf(
    guideKeystorePath,
    guideStorePassword,
    guideKeyAlias,
    guideKeyPassword
).all { !it.isNullOrBlank() }

android {
    namespace = "app.guide.assistant"
    compileSdk = 37

    defaultConfig {
        applicationId = "app.guide.assistant"
        minSdk = 37
        targetSdk = 37
        versionCode = providers.gradleProperty("guideVersionCode").orElse("4").get().toInt()
        versionName = providers.gradleProperty("guideVersionName").orElse("0.4.0").get()
        ndk { abiFilters += listOf("arm64-v8a") }
        externalNativeBuild {
            cmake {
                cppFlags += listOf("-std=c++17")
                arguments += listOf("-DANDROID_STL=c++_shared")
            }
        }
    }

    ndkVersion = "27.2.12479018"

    signingConfigs {
        create("guideRelease") {
            if (guideSigningReady) {
                storeFile = file(requireNotNull(guideKeystorePath))
                storePassword = guideStorePassword
                keyAlias = guideKeyAlias
                keyPassword = guideKeyPassword
            }
        }
    }

    buildTypes {
        debug {
            if (guideSigningReady) {
                signingConfig = signingConfigs.getByName("guideRelease")
            }
        }
        release {
            if (guideSigningReady) {
                signingConfig = signingConfigs.getByName("guideRelease")
            }
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures { compose = true }
}

dependencies {
    implementation("androidx.activity:activity-compose:1.13.1")
    val composeBom = platform("androidx.compose:compose-bom:2026.09.00")
    implementation(composeBom)
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.runtime:runtime")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
    implementation("io.github.kyant0:backdrop:2.0.2")
    implementation("io.noties.markwon:core:4.6.2")
    implementation("io.noties.markwon:ext-tables:4.6.2")
    debugImplementation("androidx.compose.ui:ui-tooling")
}