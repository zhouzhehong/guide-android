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


val guidePingFangMediumBlobSha = "00b9dccca674ca0547f26da8e43165a545a4f554"
val guidePingFangMediumFontUrl =
    "https://raw.githubusercontent.com/refinec/PingFangSC/ec0d24064c7573bea6416b00d719d4ba5342a452/ttf/PingFangSC-Medium.ttf"
val guidePingFangResourceDirectory = layout.buildDirectory.dir("generated/guide-pingfang-res")
val guidePingFangFontFile = guidePingFangResourceDirectory.map { it.file("font/pingfangsc_medium.ttf") }

fun guideGitBlobSha1(file: java.io.File): String {
    val digest = MessageDigest.getInstance("SHA-1")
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

val prepareGuidePingFangFont = tasks.register("prepareGuidePingFangFont") {
    inputs.property("fontBlobSha", guidePingFangMediumBlobSha)
    inputs.property("fontUrl", guidePingFangMediumFontUrl)
    outputs.file(guidePingFangFontFile)
    doLast {
        val target = guidePingFangFontFile.get().asFile
        target.parentFile.mkdirs()

        if (!target.isFile || guideGitBlobSha1(target) != guidePingFangMediumBlobSha) {
            val temporary = target.resolveSibling(target.name + ".part")
            temporary.delete()
            try {
                val connection = URL(guidePingFangMediumFontUrl).openConnection() as HttpURLConnection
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
                check(guideGitBlobSha1(temporary) == guidePingFangMediumBlobSha) {
                    "PingFang SC Medium font verification failed; refusing to package an unexpected font asset."
                }
                check(temporary.renameTo(target)) {
                    "Could not atomically place the verified PingFang SC Medium font resource."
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
        guidePingFangResourceDirectory.get().asFile.absolutePath
    )
}

tasks.named("preBuild").configure {
    dependsOn(prepareGuidePingFangFont)
}

dependencies {
    implementation("androidx.activity:activity-compose:1.13.1")
    val composeBom = platform("androidx.compose:compose-bom:2026.09.00")
    implementation(composeBom)
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.runtime:runtime")
    implementation("androidx.compose.runtime:runtime-saveable")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
    implementation("io.github.kyant0:backdrop:2.0.2")
    implementation("io.github.kyant0:shapes:1.2.1")
    implementation("io.noties.markwon:core:4.6.2")
    implementation("io.noties.markwon:ext-tables:4.6.2")
    debugImplementation("androidx.compose.ui:ui-tooling")
}