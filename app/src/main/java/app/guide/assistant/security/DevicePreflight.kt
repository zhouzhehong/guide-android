package app.guide.assistant.security

import android.app.ActivityManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import java.io.File
import java.time.Instant
import java.util.Locale

/**
 * Local device admission checks with a copyable diagnostic trail.
 *
 * Kernel version is recorded for diagnosis only. It is not used as an admission rule.
 * Local Root/Hook indicators are heuristic and cannot prove the absence of a kernel-level Root.
 */
data class DevicePreflightResult(
    val advertisedRamBytes: Long?,
    val kernelVisibleRamBytes: Long?,
    val ramReadable: Boolean,
    val ramSupported: Boolean,
    val environmentRisk: Boolean,
    val riskFindings: List<String>,
    val androidRelease: String,
    val apiLevel: Int,
    val apiLevelFull: Int,
    val kernelRelease: String,
    val kernelVersion: String,
    val diagnosticReport: String
) {
    val allowed: Boolean
        get() = ramReadable && ramSupported && !environmentRisk
}

private data class EnvironmentScan(
    val findings: List<String>,
    val lines: List<String>
)

object DevicePreflight {
    private const val MIN_ADVERTISED_RAM_BYTES = 12_000_000_000L
    private val riskPackages = listOf(
        "com.topjohnwu.magisk", "com.topjohnwu.magisk.debug", "com.topjohnwu.magisk.alpha",
        "me.weishu.kernelsu", "me.weishu.kernelsu.user", "com.rifsxd.ksunext",
        "me.bmax.apatch", "com.apatch.manager", "org.lsposed.manager",
        "com.tsng.hidemyapplist", "org.meowcat.edxposed.manager",
        "de.robv.android.xposed.installer", "com.saurik.substrate"
    )

    private val riskPaths = listOf(
        "/system/bin/su", "/system/xbin/su", "/sbin/su", "/vendor/bin/su",
        "/product/bin/su", "/system/app/Superuser.apk", "/system/priv-app/Superuser.apk",
        "/data/local/bin/su", "/data/local/xbin/su",
        "/data/adb/magisk", "/data/adb/modules", "/data/adb/modules_update",
        "/data/adb/service.d", "/data/adb/post-fs-data.d", "/data/adb/ksu",
        "/data/adb/ap", "/data/adb/lspd", "/sbin/.magisk"
    )

    private val runtimeMarkers = listOf(
        "magisk", "zygisk", "riru", "lsposed", "xposed",
        "kernelsu", "apatch", "frida", "substrate"
    )

    fun inspect(context: Context): DevicePreflightResult {
        val memorySnapshot = runCatching {
            val service = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
                ?: return@runCatching null
            ActivityManager.MemoryInfo().also(service::getMemoryInfo)
        }.getOrNull()

        val advertisedRam = memorySnapshot?.advertisedMem?.takeIf { it > 0L }
        val kernelVisibleRam = memorySnapshot?.totalMem?.takeIf { it > 0L }

        // Admission is based ONLY on Android's official advertisedMem API. Android defines
        // this as the retail-display memory capacity seen by the end user. totalMem is
        // retained in the diagnostic report only; kernel-reserved memory must not downgrade
        // the marketed physical RAM tier or independently block a supported device.
        val advertisedPass = advertisedRam != null &&
            advertisedRam >= MIN_ADVERTISED_RAM_BYTES
        val ramSupported = advertisedPass
        val ramReadable = advertisedRam != null

        val environment = scanEnvironment(context)
        val androidRelease = Build.VERSION.RELEASE ?: "unknown"
        val apiLevel = Build.VERSION.SDK_INT
        val apiLevelFull = Build.VERSION.SDK_INT_FULL
        val kernelRelease = readProc("/proc/sys/kernel/osrelease")
            ?: System.getProperty("os.version").orEmpty().ifBlank { "unknown" }
        val kernelVersion = readProc("/proc/version") ?: "unavailable"

        val result = DevicePreflightResult(
            advertisedRamBytes = advertisedRam,
            kernelVisibleRamBytes = kernelVisibleRam,
            ramReadable = ramReadable,
            ramSupported = ramSupported,
            environmentRisk = environment.findings.isNotEmpty(),
            riskFindings = environment.findings,
            androidRelease = androidRelease,
            apiLevel = apiLevel,
            apiLevelFull = apiLevelFull,
            kernelRelease = kernelRelease,
            kernelVersion = kernelVersion,
            diagnosticReport = ""
        )

        val report = buildString {
            appendLine("========== GUIDE DEVICE PREFLIGHT ==========")
            appendLine("Timestamp: " + Instant.now().toString())
            appendLine("App: " + appVersion(context))
            appendLine("Manufacturer: " + Build.MANUFACTURER)
            appendLine("Brand: " + Build.BRAND)
            appendLine("Model: " + Build.MODEL)
            appendLine("Device: " + Build.DEVICE)
            appendLine("Product: " + Build.PRODUCT)
            appendLine("Board: " + Build.BOARD)
            appendLine("Android release: " + androidRelease)
            appendLine("API level: " + apiLevel)
            appendLine("API level full: " + apiLevelFull)
            appendLine("Security patch: " + Build.VERSION.SECURITY_PATCH)
            appendLine("Build ID: " + Build.ID)
            appendLine("Build tags: " + (Build.TAGS ?: "unknown"))
            appendLine("Build fingerprint: " + Build.FINGERPRINT)
            appendLine("Supported ABIs: " + Build.SUPPORTED_ABIS.joinToString())
            appendLine()
            appendLine("[MEMORY]")
            appendLine("advertisedMem bytes: " + (advertisedRam?.toString() ?: "unavailable"))
            appendLine("advertisedMem: " + formatBytes(advertisedRam))
            appendLine("totalMem bytes: " + (kernelVisibleRam?.toString() ?: "unavailable"))
            appendLine("totalMem: " + formatBytes(kernelVisibleRam))
            appendLine("advertisedMem threshold: " + MIN_ADVERTISED_RAM_BYTES)
            appendLine("advertisedMem pass: " + advertisedPass)
            appendLine("totalMem admission use: false (diagnostic only)")
            appendLine("RAM admission source: ActivityManager.MemoryInfo.advertisedMem only")
            appendLine("RAM readable: " + ramReadable)
            appendLine("RAM accepted: " + ramSupported)
            appendLine()
            appendLine("[KERNEL - INFORMATION ONLY, NOT AN ADMISSION RULE]")
            appendLine("Kernel release: " + kernelRelease)
            appendLine("Kernel version: " + kernelVersion)
            appendLine()
            appendLine("[ENVIRONMENT CHECKS]")
            environment.lines.forEach { appendLine(it) }
            appendLine("Environment risk: " + result.environmentRisk)
            appendLine("Environment findings:")
            if (environment.findings.isEmpty()) {
                appendLine("  none")
            } else {
                environment.findings.forEach { appendLine("  - " + it) }
            }
            appendLine()
            appendLine("[FINAL]")
            appendLine("Allowed: " + result.allowed)
            appendLine("Note: local heuristic checks cannot prove the absence of all Root/Hook methods.")
            appendLine("Privacy: no serial number, IMEI, phone number, account, Wi-Fi MAC or location is collected.")
            appendLine("============================================")
        }

        val savedReport = DeviceDiagnosticLog.append(context, report)
        return result.copy(diagnosticReport = savedReport)
    }

    private fun scanEnvironment(context: Context): EnvironmentScan {
        val findings = mutableListOf<String>()
        val lines = mutableListOf<String>()

        val buildTags = Build.TAGS.orEmpty()
        val testKeys = buildTags.contains("test-keys", ignoreCase = true)
        lines += "Build.TAGS test-keys: " + testKeys
        if (testKeys) findings += "Build.TAGS contains test-keys"

        // /data/adb is a shared data location used by several tools and may remain
        // on otherwise stock devices. Its existence alone is not evidence of active
        // Root, and must never block startup. More specific framework paths below
        // remain monitored as heuristic indicators.
        val adbDataDirectoryExists = runCatching { File("/data/adb").exists() }
            .getOrDefault(false)
        lines += "Generic /data/adb directory exists: " + adbDataDirectoryExists +
            " (informational only; not an admission rule)"

        riskPaths.forEach { path ->
            val exists = runCatching { File(path).exists() }.getOrDefault(false)
            if (exists) findings += "Known Root path exists: " + path
        }
        lines += "Root path scan: " + riskPaths.size + " specific paths checked; matches=" +
            findings.count { it.startsWith("Known Root path exists:") }
        findings.filter { it.startsWith("Known Root path exists:") }
            .forEach { lines += it }

        val packageMatchesBefore = findings.size
        val packageChecks = mutableListOf<String>()
        riskPackages.forEach { packageName ->
            try {
                context.packageManager.getPackageInfo(
                    packageName,
                    PackageManager.PackageInfoFlags.of(0L)
                )
                findings += "Known Root/Hook manager package installed: " + packageName
                packageChecks += packageName + "=FOUND"
            } catch (_: PackageManager.NameNotFoundException) {
                packageChecks += packageName + "=not-found"
            } catch (error: Exception) {
                packageChecks += packageName + "=query-error:" + error.javaClass.simpleName
            }
        }
        lines += "Known manager package scan: " + riskPackages.size + " checked; matches=" +
            (findings.size - packageMatchesBefore)
        packageChecks.filter { it.endsWith("=FOUND") || it.contains("query-error") }
            .forEach { lines += "  " + it }

        val propertyNames = listOf(
            "ro.debuggable",
            "ro.secure",
            "ro.boot.flash.locked",
            "ro.boot.vbmeta.device_state",
            "ro.boot.verifiedbootstate",
            "ro.boot.veritymode"
        )
        val properties = propertyNames.associateWith { readSystemProperty(it) }
        properties.forEach { (name, value) ->
            lines += "getprop " + name + "=" + (value ?: "<unavailable>")
        }

        if (properties["ro.debuggable"] == "1") {
            findings += "ro.debuggable=1"
        }
        if (properties["ro.secure"] == "0") {
            findings += "ro.secure=0"
        }
        if (properties["ro.boot.flash.locked"] == "0") {
            findings += "ro.boot.flash.locked=0 (bootloader reports unlocked)"
        }
        if (properties["ro.boot.vbmeta.device_state"] == "unlocked") {
            findings += "ro.boot.vbmeta.device_state=unlocked"
        }
        val verifiedBoot = properties["ro.boot.verifiedbootstate"]
        if (verifiedBoot != null && verifiedBoot != "green") {
            findings += "ro.boot.verifiedbootstate=" + verifiedBoot
        }
        if (properties["ro.boot.veritymode"] == "disabled") {
            findings += "ro.boot.veritymode=disabled"
        }

        val sources = listOf("/proc/self/maps", "/proc/self/mounts", "/proc/cmdline")
        sources.forEach { path ->
            val content = runCatching { File(path).readText().lowercase(Locale.ROOT) }.getOrNull()
            if (content == null) {
                lines += "Runtime marker scan " + path + ": unreadable"
            } else {
                val matches = runtimeMarkers.filter { content.contains(it) }
                lines += "Runtime marker scan " + path + ": " +
                    if (matches.isEmpty()) "no markers" else "matches=" + matches.joinToString()
                matches.forEach { marker ->
                    findings += "Runtime injection marker '" + marker + "' found in " + path
                }
            }
        }

        return EnvironmentScan(findings.distinct(), lines)
    }

    private fun readSystemProperty(name: String): String? = runCatching {
        val process = Runtime.getRuntime().exec(arrayOf("/system/bin/getprop", name))
        val output = process.inputStream.bufferedReader().use { it.readText().trim() }
        process.waitFor()
        output.takeIf { it.isNotEmpty() }
    }.getOrNull()

    private fun readProc(path: String): String? =
        runCatching { File(path).readText().trim().takeIf { it.isNotEmpty() } }.getOrNull()

    private fun appVersion(context: Context): String = runCatching {
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        info.versionName + " (" + info.longVersionCode + ")"
    }.getOrDefault("unknown")

    private fun formatBytes(value: Long?): String =
        if (value == null) "unavailable"
        else String.format(Locale.ROOT, "%.2f GB (%.2f GiB)", value / 1_000_000_000.0, value / (1024.0 * 1024.0 * 1024.0))
}

private object DeviceDiagnosticLog {
    private const val MAX_LOG_CHARS = 900_000

    fun append(context: Context, entry: String): String {
        val logFile = File(File(context.filesDir, "logs"), "device-preflight.log")
        return runCatching {
            logFile.parentFile?.mkdirs()
            val existing = if (logFile.exists()) logFile.readText() else ""
            val combined = (existing + "\n\n" + entry).takeLast(MAX_LOG_CHARS)
            logFile.writeText(combined)
            logFile.readText()
        }.getOrElse {
            entry + "\n\n[LOG_WRITE_ERROR] " + it.javaClass.simpleName + ": " + it.message
        }
    }
}
