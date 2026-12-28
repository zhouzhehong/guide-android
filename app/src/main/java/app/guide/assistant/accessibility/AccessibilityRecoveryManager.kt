package app.guide.assistant.accessibility

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

/**
 * Repairs a stale system binding for a Guide accessibility service that is still enabled.
 *
 * This controller is intentionally conservative:
 * - It only operates when WRITE_SECURE_SETTINGS has been granted separately by the user.
 * - It only rebinds Guide while Guide is still present in ENABLED_ACCESSIBILITY_SERVICES.
 * - It never adds Guide back when the user has removed it from that list.
 * - It never turns on the device-wide ACCESSIBILITY_ENABLED switch.
 *
 * All settings writes and the short rebind delay run on a private worker, never the main thread.
 */
internal object AccessibilityRecoveryManager {
    private const val TAG = "GuideA11yRecovery"
    private const val BIND_GRACE_MS = 10_000L
    private const val REBIND_GAP_MS = 1_000L
    private const val STABLE_CONNECTION_MS = 60_000L
    private const val FIRST_RETRY_MS = 5_000L
    private const val MAX_RETRY_MS = 10 * 60_000L

    private val worker: ScheduledExecutorService =
        Executors.newSingleThreadScheduledExecutor { runnable ->
            Thread(runnable, "guide-a11y-recovery").apply { isDaemon = true }
        }

    // These fields are accessed only on worker.
    private var scheduledCheck: ScheduledFuture<*>? = null
    private var disconnectedAtMs: Long? = null
    private var connectedAtMs: Long? = null
    private var retryCount = 0
    private var nextRetryAtMs = 0L

    fun hasPermission(context: Context): Boolean =
        context.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS) ==
            PackageManager.PERMISSION_GRANTED

    /** Ask the worker to inspect the current system state. Repeated requests are harmless. */
    fun requestCheck(context: Context) {
        val app = context.applicationContext
        runCatching {
            worker.execute {
                scheduledCheck?.cancel(false)
                scheduledCheck = null
                inspect(app)
            }
        }.onFailure { error ->
            Log.w(TAG, "Could not queue accessibility recovery check", error)
        }
    }

    private fun inspect(context: Context) {
        val masterEnabled = runCatching {
            Settings.Secure.getInt(
                context.contentResolver,
                Settings.Secure.ACCESSIBILITY_ENABLED,
                0
            ) == 1
        }.getOrDefault(false)

        val enabledList = runCatching {
            Settings.Secure.getString(
                context.contentResolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            )
        }.getOrNull()

        // Missing from the user's enabled-services list means the user turned Guide off (or
        // Android no longer considers it enabled). Never silently add it back.
        if (!masterEnabled || !isGuideListed(context, enabledList)) {
            resetState()
            return
        }

        // This is a development-protected permission, not a runtime dialog permission.
        // Without an explicit ADB/Shizuku grant, leave the normal Android binding untouched.
        if (!hasPermission(context)) {
            resetState()
            return
        }

        val now = SystemClock.elapsedRealtime()
        if (GuideAccessibilityService.isConnected()) {
            disconnectedAtMs = null
            if (connectedAtMs == null) connectedAtMs = now
            if (now - requireNotNull(connectedAtMs) >= STABLE_CONNECTION_MS) {
                retryCount = 0
                nextRetryAtMs = 0L
            }
            return
        }

        val previousConnection = connectedAtMs
        if (previousConnection != null && now - previousConnection >= STABLE_CONNECTION_MS) {
            retryCount = 0
            nextRetryAtMs = 0L
        }
        connectedAtMs = null

        val disconnectedSince = disconnectedAtMs ?: now.also { disconnectedAtMs = it }
        val disconnectedFor = now - disconnectedSince
        if (disconnectedFor < BIND_GRACE_MS) {
            schedule(context, BIND_GRACE_MS - disconnectedFor)
            return
        }

        if (now < nextRetryAtMs) {
            schedule(context, nextRetryAtMs - now)
            return
        }

        rebindEnabledService(context)
    }

    private fun rebindEnabledService(context: Context) {
        val target = ComponentName(context, GuideAccessibilityService::class.java)
        val before = readEnabledList(context) ?: run {
            scheduleNextRetry(context)
            return
        }

        // Re-check authorization immediately before writing. A user action always wins.
        if (!deviceAccessibilityIsOn(context) || !containsComponent(before, target) ||
            !hasPermission(context)
        ) {
            resetState()
            return
        }

        val remaining = before.split(':')
            .map(String::trim)
            .filter { it.isNotEmpty() && !matchesComponent(it, target) }
            .joinToString(":")

        retryCount = (retryCount + 1).coerceAtMost(8)
        nextRetryAtMs = SystemClock.elapsedRealtime() + retryDelay(retryCount)

        try {
            check(
                Settings.Secure.putString(
                    context.contentResolver,
                    Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
                    remaining
                )
            ) { "Android rejected removal of the stale Guide service entry" }

            // Give AccessibilityManager time to observe the removal before adding it back.
            Thread.sleep(REBIND_GAP_MS)

            // Do not turn accessibility on. Abort if the global switch was turned off while
            // the service entry was temporarily absent.
            if (!deviceAccessibilityIsOn(context) || !hasPermission(context)) {
                resetState()
                return
            }

            val current = readEnabledList(context) ?: run {
                scheduleNextRetry(context)
                return
            }

            // Android may already have rebound it. Otherwise merge into the latest list so
            // changes to other accessibility services are not overwritten.
            if (containsComponent(current, target)) {
                Log.i(TAG, "Android restored the Guide accessibility entry during rebind")
                scheduleNextRetry(context)
                return
            }

            val latestEntries = current.split(':').map(String::trim).filter(String::isNotEmpty)
            val restored = (latestEntries + target.flattenToString()).distinct().joinToString(":")
            check(
                Settings.Secure.putString(
                    context.contentResolver,
                    Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
                    restored
                )
            ) { "Android rejected restoration of the Guide service entry" }

            Log.i(TAG, "Requested a fresh system binding for the already-enabled Guide service")
            scheduleNextRetry(context)
        } catch (error: InterruptedException) {
            Thread.currentThread().interrupt()
            Log.w(TAG, "Accessibility rebind was interrupted", error)
            scheduleNextRetry(context)
        } catch (error: Exception) {
            Log.w(TAG, "Accessibility rebind failed", error)
            scheduleNextRetry(context)
        }
    }

    private fun scheduleNextRetry(context: Context) {
        val remaining = (nextRetryAtMs - SystemClock.elapsedRealtime()).coerceAtLeast(0L)
        schedule(context, remaining)
    }

    private fun schedule(context: Context, delayMs: Long) {
        scheduledCheck?.cancel(false)
        val app = context.applicationContext
        scheduledCheck = worker.schedule(
            {
                scheduledCheck = null
                inspect(app)
            },
            delayMs.coerceAtLeast(250L),
            TimeUnit.MILLISECONDS
        )
    }

    private fun retryDelay(attempt: Int): Long {
        val shift = (attempt - 1).coerceIn(0, 7)
        return (FIRST_RETRY_MS shl shift).coerceAtMost(MAX_RETRY_MS)
    }

    private fun resetState() {
        scheduledCheck?.cancel(false)
        scheduledCheck = null
        disconnectedAtMs = null
        connectedAtMs = null
        retryCount = 0
        nextRetryAtMs = 0L
    }

    private fun deviceAccessibilityIsOn(context: Context): Boolean = runCatching {
        Settings.Secure.getInt(
            context.contentResolver,
            Settings.Secure.ACCESSIBILITY_ENABLED,
            0
        ) == 1
    }.getOrDefault(false)

    private fun readEnabledList(context: Context): String? = runCatching {
        Settings.Secure.getString(
            context.contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ) ?: ""
    }.getOrNull()

    private fun isGuideListed(context: Context, value: String?): Boolean =
        containsComponent(value, ComponentName(context, GuideAccessibilityService::class.java))

    private fun containsComponent(value: String?, target: ComponentName): Boolean =
        value.orEmpty().split(':').any { matchesComponent(it, target) }

    private fun matchesComponent(value: String, target: ComponentName): Boolean {
        val parsed = ComponentName.unflattenFromString(value.trim()) ?: return false
        val normalizedClass = if (parsed.className.startsWith(".")) {
            parsed.packageName + parsed.className
        } else {
            parsed.className
        }
        return parsed.packageName == target.packageName && normalizedClass == target.className
    }
}
