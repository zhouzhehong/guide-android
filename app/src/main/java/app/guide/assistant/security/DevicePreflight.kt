package app.guide.assistant.security

import android.app.ActivityManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import java.io.File
import java.util.Locale

/**
 * Initial local device admission checks.
 * A marketed 12 GB device may report somewhat less to Android because firmware/kernel
 * reserve memory. The 11.0 decimal-GB threshold is provisional and must be calibrated
 * on the target Find X6 Pro before release.
 *
 * Local indicators are heuristic and cannot prove the absence of a kernel-level Root.
 */
data class DevicePreflightResult(
    val totalRamBytes: Long?,
    val ramReadable: Boolean,
    val ramSupported: Boolean,
    val environmentRisk: Boolean
) {
    val allowed: Boolean get() = ramReadable && ramSupported && !environmentRisk
}

object DevicePreflight {
    private const val MIN_REPORTED_RAM_BYTES = 11_000_000_000L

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
        "/data/local/bin/su", "/data/local/xbin/su", "/data/adb",
        "/data/adb/magisk", "/data/adb/modules", "/data/adb/modules_update",
        "/data/adb/service.d", "/data/adb/post-fs-data.d", "/data/adb/ksu",
        "/data/adb/ap", "/data/adb/lspd", "/sbin/.magisk"
    )

    private val runtimeMarkers = listOf(
        "magisk", "zygisk", "riru", "lsposed", "xposed",
        "kernelsu", "apatch", "frida", "substrate"
    )

    fun inspect(context: Context): DevicePreflightResult {
        val ram = runCatching {
            val service = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
                ?: return@runCatching null
            service.memoryInfo.totalMem.takeIf { it > 0L }
        }.getOrNull()

        val environmentRisk = hasKnownRiskPaths() ||
            hasKnownRiskPackages(context) ||
            hasUntrustedBuildState() ||
            hasRuntimeInjectionMarkers()

        return DevicePreflightResult(
            totalRamBytes = ram,
            ramReadable = ram != null,
            ramSupported = ram != null && ram >= MIN_REPORTED_RAM_BYTES,
            environmentRisk = environmentRisk
        )
    }

    private fun hasKnownRiskPaths(): Boolean =
        riskPaths.any { path -> runCatching { File(path).exists() }.getOrDefault(false) }

    private fun hasKnownRiskPackages(context: Context): Boolean {
        val pm = context.packageManager
        return riskPackages.any { name ->
            runCatching {
                pm.getPackageInfo(name, PackageManager.PackageInfoFlags.of(0L))
            }.isSuccess
        }
    }

    private fun hasUntrustedBuildState(): Boolean {
        if (Build.TAGS?.contains("test-keys", ignoreCase = true) == true) return true

        fun prop(name: String): String? = runCatching {
            Runtime.getRuntime().exec(arrayOf("/system/bin/getprop", name))
                .inputStream.bufferedReader()
                .use { it.readText().trim().lowercase(Locale.ROOT) }
                .takeIf(String::isNotEmpty)
        }.getOrNull()

        if (prop("ro.debuggable") == "1") return true
        if (prop("ro.secure") == "0") return true
        if (prop("ro.boot.flash.locked") == "0") return true
        if (prop("ro.boot.vbmeta.device_state") == "unlocked") return true
        val verifiedBoot = prop("ro.boot.verifiedbootstate")
        if (verifiedBoot != null && verifiedBoot != "green") return true
        if (prop("ro.boot.veritymode") == "disabled") return true
        return false
    }

    private fun hasRuntimeInjectionMarkers(): Boolean {
        val sources = listOf("/proc/self/maps", "/proc/self/mounts", "/proc/cmdline")
        return sources.any { path ->
            val content = runCatching { File(path).readText().lowercase(Locale.ROOT) }.getOrNull()
                ?: return@any false
            runtimeMarkers.any(content::contains)
        }
    }
}
