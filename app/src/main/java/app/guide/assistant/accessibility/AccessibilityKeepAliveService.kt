package app.guide.assistant.accessibility

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Process
import java.io.File
import java.io.RandomAccessFile

/**
 * A user-visible foreground process guard for the explicitly enabled accessibility feature.
 *
 * It does not attempt to change Android's accessibility permission or secretly re-enable the
 * service. It keeps Guide's process at foreground-service importance while the user has enabled
 * phone operation, and exposes whether Android has actually connected the AccessibilityService.
 */
class AccessibilityKeepAliveService : Service() {
    companion object {
        private const val CHANNEL_ID = "guide_accessibility_keepalive_v2"
        private const val LEGACY_CHANNEL_ID = "guide_accessibility_keepalive"
        private const val NOTIFICATION_ID = 3710
        private const val MONITOR_INTERVAL_MS = 15_000L

        /**
         * This call originates in the main process while the Activity is visible. Do not keep
         * a process-local "already started" flag here: this object is loaded separately in
         * :a11y, so a flag in the UI process cannot truthfully describe the remote service.
         * Repeated start requests are idempotent; onStartCommand refreshes the existing monitor.
         */
        fun sync(context: Context, enabled: Boolean) {
            val appContext = context.applicationContext
            val intent = Intent(appContext, AccessibilityKeepAliveService::class.java)
            val userActivated = AccessibilityUserActivation.isActivated(appContext)
            val accessibilityEnabled = GuideAccessibilityService.isEnabled(appContext)

            // Every startup path is gated here, not just the Activity path. An automatically
            // rebound AccessibilityService must never create our keepalive service before the
            // user has opened Guide in this installation.
            if (!enabled || !userActivated || !accessibilityEnabled) {
                val reason = when {
                    !enabled -> "requested_stop"
                    !userActivated -> "user_not_activated"
                    else -> "accessibility_not_enabled"
                }
                GuideAccessibilityLifecycleLog.record(
                    appContext,
                    "keepalive:start_blocked reason=$reason user_activated=$userActivated" +
                        " accessibility_enabled=$accessibilityEnabled"
                )
                runCatching { appContext.stopService(intent) }
                return
            }

            runCatching {
                appContext.startForegroundService(intent)
            }.onFailure { error ->
                GuideAccessibilityLifecycleLog.record(
                    appContext,
                    "keepalive:start_failed:" + (error.message ?: error.javaClass.simpleName)
                )
            }
        }
    }

    private val handler = Handler(Looper.getMainLooper())
    private var lastConnected: Boolean? = null
    private var lastNotificationBlockReason: String? = null
    private var foregroundStarted = false

    /**
     * The notification is user-dismissible on recent Android releases even while the FGS lives.
     * Reconcile it periodically instead of assuming the FGS notification remains in the drawer.
     */
    private val monitor = object : Runnable {
        override fun run() {
            if (!GuideAccessibilityService.isEnabled(this@AccessibilityKeepAliveService)) {
                val cleared = AccessibilityUserActivation.setActivated(this@AccessibilityKeepAliveService, false)
                GuideAccessibilityLifecycleLog.record(
                    this@AccessibilityKeepAliveService,
                    "keepalive:permission_disabled activation_cleared=$cleared"
                )
                stopSelf()
                return
            }
            if (!AccessibilityUserActivation.isActivated(this@AccessibilityKeepAliveService)) {
                GuideAccessibilityLifecycleLog.record(
                    this@AccessibilityKeepAliveService,
                    "keepalive:user_activation_missing"
                )
                stopSelf()
                return
            }

            refreshForegroundNotification("periodic_monitor")
            handler.postDelayed(this, MONITOR_INTERVAL_MS)
        }
    }

    private fun notificationBlockReason(manager: NotificationManager): String? {
        if (
            Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return "post_notifications_permission_denied"
        if (!manager.areNotificationsEnabled()) return "app_notifications_disabled"
        val channel = manager.getNotificationChannel(CHANNEL_ID)
        if (channel == null) return "notification_channel_missing"
        if (channel.importance == NotificationManager.IMPORTANCE_NONE) return "notification_channel_blocked"
        return null
    }

    private fun hasActiveForegroundNotification(manager: NotificationManager): Boolean =
        runCatching {
            manager.activeNotifications.any { it.id == NOTIFICATION_ID }
        }.getOrDefault(false)

    /**
     * Reconciles the state held by ActivityManager with the notification currently visible to
     * the user. If the user dismisses the FGS notification, re-enter foreground with the same ID
     * so Android is asked to publish it again. Respect app/channel notification controls.
     */
    private fun refreshForegroundNotification(reason: String) {
        val connected = GuideAccessibilityService.isConnected()
        val manager = notificationManager()
        val blockedReason = notificationBlockReason(manager)

        if (blockedReason != null) {
            if (lastNotificationBlockReason != blockedReason) {
                GuideAccessibilityLifecycleLog.record(
                    this,
                    "keepalive:notification_suppressed reason=$blockedReason source=$reason"
                )
                lastNotificationBlockReason = blockedReason
            }
            lastConnected = connected
            return
        }
        lastNotificationBlockReason = null

        val notificationPresent = hasActiveForegroundNotification(manager)
        val stateChanged = lastConnected != connected
        if (!notificationPresent) {
            lastConnected = connected
            GuideAccessibilityLifecycleLog.record(
                this,
                "keepalive:notification_missing_republish source=$reason connected=$connected"
            )
            runCatching { startAsForeground() }.onFailure { error ->
                GuideAccessibilityLifecycleLog.record(
                    this,
                    "keepalive:notification_republish_failed:" +
                        (error.message ?: error.javaClass.simpleName).take(180)
                )
            }
        } else if (stateChanged) {
            lastConnected = connected
            manager.notify(NOTIFICATION_ID, buildNotification(connected))
            GuideAccessibilityLifecycleLog.record(
                this,
                if (connected) "keepalive:accessibility_connected"
                else "keepalive:accessibility_disconnected"
            )
        }
    }

    override fun onCreate() {
        super.onCreate()
        // Do not create a channel or publish a notification here. Android may recreate a START_STICKY service with
        // a null intent after process death; the activation and accessibility gates must run
        // in onStartCommand before this service is promoted to foreground.
        GuideAccessibilityLifecycleLog.record(
            this,
            "keepalive:onCreate_waiting_for_activation pid=" + Process.myPid() +
                " pss_kb=" + android.os.Debug.getPss()
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val userActivated = AccessibilityUserActivation.isActivated(this)
        val accessibilityEnabled = GuideAccessibilityService.isEnabled(this)
        if (!userActivated || !accessibilityEnabled) {
            val activationCleared = if (userActivated && !accessibilityEnabled) {
                AccessibilityUserActivation.setActivated(this, false)
            } else {
                false
            }
            GuideAccessibilityLifecycleLog.record(
                this,
                "keepalive:start_rejected user_activated=$userActivated" +
                    " accessibility_enabled=$accessibilityEnabled activation_cleared=$activationCleared"
            )
            stopSelf(startId)
            return START_NOT_STICKY
        }

        if (!foregroundStarted) {
            ensureNotificationChannel()
            startAsForeground()
        }
        GuideAccessibilityLifecycleLog.record(this, "keepalive:onStartCommand user_activated=true")
        handler.removeCallbacks(monitor)
        handler.post(monitor)
        return START_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        val accessibilityEnabled = GuideAccessibilityService.isEnabled(this)
        val userActivated = AccessibilityUserActivation.isActivated(this)
        GuideAccessibilityLifecycleLog.record(
            this,
            "keepalive:onTaskRemoved user_activated=$userActivated accessibility_enabled=$accessibilityEnabled"
        )
        // Removing the launcher task is not a user request to stop the feature. Keep the
        // foreground service alive while both explicit activation and system authorization hold.
        if (!accessibilityEnabled) {
            val cleared = AccessibilityUserActivation.setActivated(this, false)
            GuideAccessibilityLifecycleLog.record(this, "keepalive:task_removed_permission_disabled activation_cleared=$cleared")
        }
        if (!userActivated || !accessibilityEnabled) {
            stopSelf()
            super.onTaskRemoved(rootIntent)
            return
        }
        refreshForegroundNotification("task_removed")
        handler.removeCallbacks(monitor)
        handler.postDelayed(monitor, MONITOR_INTERVAL_MS)
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        handler.removeCallbacks(monitor)
        GuideAccessibilityLifecycleLog.record(this, "keepalive:onDestroy")
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun startAsForeground() {
        val connected = GuideAccessibilityService.isConnected()
        val notification = buildNotification(connected)
        try {
            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
            foregroundStarted = true
            lastConnected = connected
            GuideAccessibilityLifecycleLog.record(this, "keepalive:foreground_started " + notificationStateForLog())
        } catch (error: Exception) {
            GuideAccessibilityLifecycleLog.record(
                this,
                "keepalive:foreground_start_failed:" +
                    (error.message ?: error.javaClass.simpleName).take(180)
            )
            throw error
        }
    }

    private fun notificationStateForLog(): String {
        val manager = notificationManager()
        val channel = manager.getNotificationChannel(CHANNEL_ID)
        val postPermission = Build.VERSION.SDK_INT < 33 ||
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        val active = hasActiveForegroundNotification(manager)
        return "post_permission=$postPermission app_enabled=${manager.areNotificationsEnabled()}" +
            " channel_importance=${channel?.importance ?: -1} active=$active"
    }

    private fun ensureNotificationChannel() {
        val manager = notificationManager()
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return

        // Channel importance is immutable after creation. The legacy channel was created as
        // IMPORTANCE_LOW, which allows the OS/OEM to hide its silent status-bar icon. Migrate
        // to a new channel with DEFAULT visibility while keeping it silent.
        val legacyChannel = manager.getNotificationChannel(LEGACY_CHANNEL_ID)
        val importance = when {
            legacyChannel == null -> NotificationManager.IMPORTANCE_DEFAULT
            legacyChannel.importance == NotificationManager.IMPORTANCE_NONE ->
                NotificationManager.IMPORTANCE_NONE
            legacyChannel.hasUserSetImportance() -> legacyChannel.importance
            else -> NotificationManager.IMPORTANCE_DEFAULT
        }
        val channel = NotificationChannel(
            CHANNEL_ID,
            "手机操作服务状态",
            importance
        ).apply {
            description = "显示指南无障碍服务的后台运行和连接状态"
            setShowBadge(false)
            lockscreenVisibility = Notification.VISIBILITY_PRIVATE
            enableVibration(false)
            setSound(null, null)
        }
        manager.createNotificationChannel(channel)
        GuideAccessibilityLifecycleLog.record(
            this,
            "keepalive:channel_created id=$CHANNEL_ID importance=$importance" +
                " legacy_importance=${legacyChannel?.importance ?: -1}" +
                " legacy_user_set_importance=${legacyChannel?.hasUserSetImportance() ?: false}"
        )
    }

    private fun notificationManager(): NotificationManager =
        requireNotNull(getSystemService(NotificationManager::class.java)) {
            "NotificationManager is unavailable"
        }

    private fun buildNotification(connected: Boolean): Notification {
        val openApp = Intent().apply {
            component = ComponentName(packageName, packageName + ".MainActivity")
            flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            this,
            NOTIFICATION_ID,
            openApp,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_manage)
            .setContentTitle("指南手机操作服务")
            .setContentText(
                if (connected) {
                    "已连接 · 后台保持运行"
                } else {
                    "授权仍开启，但系统服务尚未连接"
                }
            )
            .setCategory(Notification.CATEGORY_SERVICE)
            // Do not let Android defer visibility of the foreground-service notification.
            .setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setContentIntent(pendingIntent)
            .build()
    }
}

/**
 * Private, bounded lifecycle breadcrumbs. No screen text, app content or user data is recorded.
 */
internal object GuideAccessibilityLifecycleLog {
    private const val FILE_NAME = "accessibility-lifecycle.log"
    private const val MAX_BYTES = 48 * 1024L
    private const val RETAIN_BYTES = 24 * 1024

    /**
     * The log lives in app-private storage shared by the main and :a11y processes.
     * A JVM monitor alone is process-local, so every read/modify/write is also guarded
     * by an OS file lock to prevent interleaved appends and truncation across processes.
     */
    @Synchronized
    fun record(context: Context, event: String) {
        runCatching {
            val file = File(context.filesDir, FILE_NAME)
            RandomAccessFile(file, "rw").use { log ->
                log.channel.lock().use {
                    if (log.length() > MAX_BYTES) {
                        val retainedSize = minOf(log.length(), RETAIN_BYTES.toLong()).toInt()
                        val tail = ByteArray(retainedSize)
                        log.seek(log.length() - retainedSize)
                        log.readFully(tail)
                        log.setLength(0L)
                        log.seek(0L)
                        log.write(tail)
                        tail.fill(0)
                    }

                    val line = System.currentTimeMillis().toString() +
                        "\tpid=" + Process.myPid() + "\t" + event.take(300) + "\n"
                    log.seek(log.length())
                    log.write(line.toByteArray(Charsets.UTF_8))
                }
            }
        }
    }

    @Synchronized
    fun export(context: Context): String {
        val output = StringBuilder()
        output.appendLine("Guide accessibility diagnostics")
        output.appendLine("exported_at_ms=" + System.currentTimeMillis())
        output.appendLine("app_version=" + runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName
        }.getOrNull().orEmpty())
        output.appendLine("sdk=" + android.os.Build.VERSION.SDK_INT)
        output.appendLine("manufacturer=" + android.os.Build.MANUFACTURER.take(80))
        output.appendLine("device=" + android.os.Build.DEVICE.take(80))
        output.appendLine("accessibility_authorized=" + GuideAccessibilityService.isEnabled(context))
        output.appendLine("user_activated=" + AccessibilityUserActivation.isActivated(context))
        output.appendLine("accessibility_service_process=" + context.packageName + ":a11y")
        output.appendLine("service_instance_state=see a11y lifecycle entries below")
        output.appendLine("diagnostic_export_process_pid=" + Process.myPid())

        val notificationManager = context.getSystemService(NotificationManager::class.java)
        val notificationChannel = notificationManager?.getNotificationChannel("guide_accessibility_keepalive_v2")
        val legacyNotificationChannel = notificationManager?.getNotificationChannel("guide_accessibility_keepalive")
        val notificationPermissionGranted = Build.VERSION.SDK_INT < 33 ||
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        val notificationActive = runCatching {
            notificationManager?.activeNotifications?.any { it.id == 3710 } == true
        }.getOrDefault(false)
        output.appendLine()
        output.appendLine("[notification_state]")
        output.appendLine("post_notifications_permission_granted=$notificationPermissionGranted")
        output.appendLine("app_notifications_enabled=${notificationManager?.areNotificationsEnabled() == true}")
        output.appendLine("keepalive_channel_id=guide_accessibility_keepalive_v2")
        output.appendLine("keepalive_channel_exists=${notificationChannel != null}")
        output.appendLine("keepalive_channel_importance=${notificationChannel?.importance ?: -1}")
        output.appendLine("keepalive_channel_user_set_importance=${notificationChannel?.hasUserSetImportance() ?: false}")
        output.appendLine("keepalive_legacy_channel_importance=${legacyNotificationChannel?.importance ?: -1}")
        output.appendLine("keepalive_notification_active=$notificationActive")

        val activityManager = context.getSystemService(android.app.ActivityManager::class.java)
        val exits = runCatching {
            activityManager?.getHistoricalProcessExitReasons(context.packageName, 0, 8).orEmpty()
        }.getOrDefault(emptyList())
        output.appendLine()
        output.appendLine("[historical_process_exits]")
        exits.forEach { info ->
            output.appendLine(
                "time=${info.timestamp}\tpid=${info.pid}\treason=${info.reason}" +
                    "\tstatus=${info.status}\timportance=${info.importance}" +
                    "\tprocess=${info.processName.take(120)}\tdescription=${info.description.orEmpty().take(240)}"
            )
        }

        output.appendLine()
        output.appendLine("[running_app_processes]")
        val runningProcesses = runCatching {
            activityManager?.runningAppProcesses.orEmpty().filter { process ->
                process.processName == context.packageName ||
                    process.processName.startsWith(context.packageName + ":")
            }
        }.getOrDefault(emptyList())
        if (runningProcesses.isEmpty()) {
            output.appendLine("no_own_running_processes_visible_to_activity_manager")
        } else {
            runningProcesses.forEach { process ->
                output.appendLine(
                    "process=${process.processName.take(120)}" +
                        "\tpid=${process.pid}" +
                        "\timportance=${process.importance}" +
                        "\timportance_reason_code=${process.importanceReasonCode}" +
                        "\timportance_reason_pid=${process.importanceReasonPid}" +
                        "\tlast_trim_level=${process.lastTrimLevel}"
                )
            }
        }

        output.appendLine()
        output.appendLine("[lifecycle_log]")
        val logFile = File(context.filesDir, FILE_NAME)
        val lifecycleText = if (logFile.exists()) {
            runCatching {
                RandomAccessFile(logFile, "rw").use { log ->
                    log.channel.lock().use {
                        val readSize = minOf(log.length(), RETAIN_BYTES.toLong()).toInt()
                        val bytes = ByteArray(readSize)
                        log.seek(log.length() - readSize)
                        log.readFully(bytes)
                        try {
                            String(bytes, Charsets.UTF_8)
                        } finally {
                            bytes.fill(0)
                        }
                    }
                }
            }.getOrDefault("log_read_failed")
        } else {
            "no_lifecycle_log"
        }
        output.appendLine(lifecycleText)
        return output.toString().takeLast(32_000)
    }
}
