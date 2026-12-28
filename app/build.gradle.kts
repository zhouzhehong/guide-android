import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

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


val guideMiSansBlobSha = "9cbfff50be680a0baaf8b08a66f0da132c57df42"
val guideMiSansFontUrl =
    "https://raw.githubusercontent.com/imxieke/fonts/f15ef0a887ba821085b0f69800fe280b5735e25a/fonts/MiSans-Regular.ttf"
val guideMiSansResourceDirectory = layout.buildDirectory.dir("generated/guide-mi-sans-res")
val guideMiSansFontFile = guideMiSansResourceDirectory.map { it.file("font/misans_regular.ttf") }

fun guideGitBlobSha1(file: java.io.File): String {
    val digest = java.security.MessageDigest.getInstance("SHA-1")
    digest.update("blob ${file.length()}".toByteArray(Charsets.US_ASCII))
    digest.update(byteArrayOf(0))
    file.inputStream().use { input ->
        val buffer = ByteArray(32 * 1024)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            if (count > 0) digest.update(buffer, 0, count)
        }
    }
    return digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
}

val prepareGuideMiSansFont = tasks.register("prepareGuideMiSansFont") {
    inputs.property("fontBlobSha", guideMiSansBlobSha)
    inputs.property("fontUrl", guideMiSansFontUrl)
    outputs.file(guideMiSansFontFile)
    doLast {
        val target = guideMiSansFontFile.get().asFile
        target.parentFile.mkdirs()

        if (!target.isFile || guideGitBlobSha1(target) != guideMiSansBlobSha) {
            val temporary = target.resolveSibling(target.name + ".part")
            temporary.delete()
            try {
                val connection = URL(guideMiSansFontUrl).openConnection() as HttpURLConnection
                try {
                    connection.connectTimeout = 20_000
                    connection.readTimeout = 60_000
                    connection.inputStream.use { input ->
                        temporary.outputStream().use { output ->
                            input.copyTo(output, 64 * 1024)
                        }
                    }
                } finally {
                    connection.disconnect()
                }
                check(guideGitBlobSha1(temporary) == guideMiSansBlobSha) {
                    "MiSans font verification failed; refusing to package an unexpected font asset."
                }
                check(temporary.renameTo(target)) {
                    "Could not atomically place the verified MiSans font resource."
                }
            } catch (error: Exception) {
                temporary.delete()
                target.delete()
                throw error
            }
        }
    }
}

android {
    namespace = "app.guide.assistant"
    compileSdk {
        version = release(37) {
            minorApiLevel = 2
        }
    }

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
    sourceSets.getByName("main").res.directories.add(
        guideMiSansResourceDirectory.get().asFile.absolutePath
    )
}

tasks.named("preBuild").configure {
    dependsOn(prepareGuideMiSansFont)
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