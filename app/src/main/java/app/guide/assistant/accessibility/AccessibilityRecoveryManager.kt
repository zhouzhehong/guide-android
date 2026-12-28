package app.guide.assistant.accessibility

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
 * Attempts a no-ADB recovery when Android has retained the user's accessibility authorization
 * but the Guide service is no longer connected.
 *
 * Unlike the privileged DSH-style approach, this class never writes Settings.Secure.
 * It only changes Guide's own PackageManager component state briefly, then restores the exact
 * previous state. Android's AccessibilityManagerService is notified of component changes and
 * can re-read the enabled accessibility service declarations.
 *
 * This is a best-effort OEM-sensitive fallback, not a guarantee that ColorOS will rebind.
 */
internal object AccessibilityRecoveryManager {
    private const val TAG = "GuideA11yRecovery"

    private const val BIND_GRACE_MS = 10_000L
    private const val COMPONENT_RESET_HOLD_MS = 2_500L
    private const val POST_RESET_CHECK_MS = 3_000L
    private const val STABLE_CONNECTION_MS = 60_000L
    private const val FIRST_RETRY_MS = 15_000L
    private const val MAX_RETRY_MS = 10 * 60_000L
    private const val MAX_RETRIES = 8

    private const val PREFS_NAME = "guide_accessibility_recovery"
    private const val KEY_RESET_PENDING = "component_reset_pending"
    private const val KEY_ORIGINAL_COMPONENT_STATE = "original_component_state"

    private val worker: ScheduledExecutorService =
        Executors.newSingleThreadScheduledExecutor { runnable ->
            Thread(runnable, "guide-a11y-recovery").apply { isDaemon = true }
        }

    // All fields below are accessed only on the single recovery worker.
    private var scheduledInspection: ScheduledFuture<*>? = null
    private var resetInProgress = false
    private var disconnectedAtMs: Long? = null
    private var connectedAtMs: Long? = null
    private var retryCount = 0
    private var nextRetryAtMs = 0L

    fun requestCheck(context: Context) {
        val app = context.applicationContext
        runCatching {
            worker.execute {
                if (resetInProgress) return@execute
                if (!restoreInterruptedReset(app)) {
                    scheduleInspection(app, COMPONENT_RESET_HOLD_MS)
                    return@execute
                }
                inspect(app)
            }
        }.onFailure { error ->
            Log.w(TAG, "Could not queue accessibility recovery check", error)
        }
    }

    private fun inspect(context: Context) {
        // This check is read-only. The user's Secure settings list remains authoritative.
        if (!isGuideStillEnabledByUser(context)) {
            resetRecoveryState()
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
            scheduledInspection?.cancel(false)
            scheduledInspection = null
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
            scheduleInspection(context, BIND_GRACE_MS - disconnectedFor)
            return
        }

        if (now < nextRetryAtMs) {
            scheduleInspection(context, nextRetryAtMs - now)
            return
        }

        requestComponentRebind(context)
    }

    private fun requestComponentRebind(context: Context) {
        val component = ComponentName(context, GuideAccessibilityService::class.java)
        val packageManager = context.packageManager

        // Never override an explicit PackageManager-disabled state.
        val originalState = runCatching {
            packageManager.getComponentEnabledSetting(component)
        }.getOrElse { error ->
            Log.w(TAG, "Could not inspect the Guide accessibility component state", error)
            scheduleNextRetry(context)
            return
        }

        if (originalState != PackageManager.COMPONENT_ENABLED_STATE_DEFAULT &&
            originalState != PackageManager.COMPONENT_ENABLED_STATE_ENABLED
        ) {
            Log.i(TAG, "Skipping recovery because the accessibility component is explicitly disabled")
            resetRecoveryState()
            return
        }

        // Re-check immediately before the component state change. If the user disabled Guide,
        // do not touch the component.
        if (!isGuideStillEnabledByUser(context)) {
            resetRecoveryState()
            return
        }

        val preferences = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val persisted = preferences.edit()
            .putBoolean(KEY_RESET_PENDING, true)
            .putInt(KEY_ORIGINAL_COMPONENT_STATE, originalState)
            .commit()
        if (!persisted) {
            Log.w(TAG, "Could not persist the component recovery marker")
            scheduleNextRetry(context)
            return
        }

        val flags = PackageManager.DONT_KILL_APP or PackageManager.SYNCHRONOUS
        try {
            // This changes only Guide's own service component; it does not write the secure
            // enabled-accessibility list and does not grant or revoke accessibility permission.
            packageManager.setComponentEnabledSetting(
                component,
                PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                flags
            )
            resetInProgress = true
            retryCount = (retryCount + 1).coerceAtMost(MAX_RETRIES)
            nextRetryAtMs = SystemClock.elapsedRealtime() + retryDelay(retryCount)

            GuideAccessibilityLifecycleLog.record(context, "recovery:component_disabled_temporarily")
            Log.i(TAG, "Requested a PackageManager accessibility-service rescan")

            worker.schedule(
                {
                    val restored = restoreInterruptedReset(context)
                    resetInProgress = false
                    if (restored) {
                        GuideAccessibilityLifecycleLog.record(context, "recovery:component_state_restored")
                        scheduleInspection(context, POST_RESET_CHECK_MS)
                    } else {
                        Log.w(TAG, "Could not restore the original accessibility component state")
                        scheduleInspection(context, COMPONENT_RESET_HOLD_MS)
                    }
                },
                COMPONENT_RESET_HOLD_MS,
                TimeUnit.MILLISECONDS
            )
        } catch (error: Exception) {
            Log.w(TAG, "PackageManager component reset failed; ADB is not required or attempted", error)
            restoreInterruptedReset(context)
            resetInProgress = false
            scheduleNextRetry(context)
        }
    }

    /**
     * Restores a reset interrupted by process death. The marker is committed before disabling
     * the service, so a later app/foreground-service start can put the exact prior state back.
     */
    private fun restoreInterruptedReset(context: Context): Boolean {
        val preferences = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (!preferences.getBoolean(KEY_RESET_PENDING, false)) return true

        val originalState = preferences.getInt(
            KEY_ORIGINAL_COMPONENT_STATE,
            PackageManager.COMPONENT_ENABLED_STATE_DEFAULT
        )
        if (originalState != PackageManager.COMPONENT_ENABLED_STATE_DEFAULT &&
            originalState != PackageManager.COMPONENT_ENABLED_STATE_ENABLED
        ) {
            Log.w(TAG, "Invalid stored component state; refusing to apply it")
            return false
        }

        val component = ComponentName(context, GuideAccessibilityService::class.java)
        return try {
            val currentState = context.packageManager.getComponentEnabledSetting(component)
            if (currentState != originalState) {
                context.packageManager.setComponentEnabledSetting(
                    component,
                    originalState,
                    PackageManager.DONT_KILL_APP or PackageManager.SYNCHRONOUS
                )
            }
            preferences.edit()
                .remove(KEY_RESET_PENDING)
                .remove(KEY_ORIGINAL_COMPONENT_STATE)
                .commit()
        } catch (error: Exception) {
            Log.w(TAG, "Failed to restore the original component state", error)
            false
        }
    }

    private fun scheduleNextRetry(context: Context) {
        retryCount = (retryCount + 1).coerceAtMost(MAX_RETRIES)
        nextRetryAtMs = SystemClock.elapsedRealtime() + retryDelay(retryCount)
        scheduleInspection(context, nextRetryAtMs - SystemClock.elapsedRealtime())
    }

    private fun scheduleInspection(context: Context, delayMs: Long) {
        scheduledInspection?.cancel(false)
        val app = context.applicationContext
        scheduledInspection = worker.schedule(
            {
                scheduledInspection = null
                if (!resetInProgress && restoreInterruptedReset(app)) {
                    inspect(app)
                }
            },
            delayMs.coerceAtLeast(500L),
            TimeUnit.MILLISECONDS
        )
    }

    private fun retryDelay(attempt: Int): Long {
        val shift = (attempt - 1).coerceIn(0, 7)
        return (FIRST_RETRY_MS shl shift).coerceAtMost(MAX_RETRY_MS)
    }

    private fun resetRecoveryState() {
        scheduledInspection?.cancel(false)
        scheduledInspection = null
        disconnectedAtMs = null
        connectedAtMs = null
        retryCount = 0
        nextRetryAtMs = 0L
    }

    private fun isGuideStillEnabledByUser(context: Context): Boolean {
        val masterEnabled = runCatching {
            Settings.Secure.getInt(
                context.contentResolver,
                Settings.Secure.ACCESSIBILITY_ENABLED,
                0
            ) == 1
        }.getOrDefault(false)
        if (!masterEnabled) return false

        val expected = ComponentName(context, GuideAccessibilityService::class.java)
        val enabledServices = runCatching {
            Settings.Secure.getString(
                context.contentResolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            ).orEmpty()
        }.getOrDefault("")

        return enabledServices.split(':').any { flattened ->
            val actual = ComponentName.unflattenFromString(flattened.trim())
                ?: return@any false
            val actualClass = if (actual.className.startsWith(".")) {
                actual.packageName + actual.className
            } else {
                actual.className
            }
            actual.packageName == expected.packageName &&
                actualClass == expected.className
        }
    }
}
