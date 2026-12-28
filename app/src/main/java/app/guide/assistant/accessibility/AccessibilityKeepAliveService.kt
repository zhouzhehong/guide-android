package app.guide.assistant.accessibility

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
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
        private const val CHANNEL_ID = "guide_accessibility_keepalive"
        private const val NOTIFICATION_ID = 3710

        /**
         * This call originates in the main process while the Activity is visible. Do not keep
         * a process-local "already started" flag here: this object is loaded separately in
         * :a11y, so a flag in the UI process cannot truthfully describe the remote service.
         * Repeated start requests are idempotent; onStartCommand refreshes the existing monitor.
         */
        fun sync(context: Context, enabled: Boolean) {
            val appContext = context.applicationContext
            val intent = Intent(appContext, AccessibilityKeepAliveService::class.java)
            if (!enabled) {
                appContext.stopService(intent)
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

    private val monitor = object : Runnable {
        override fun run() {
            if (!GuideAccessibilityService.isEnabled(this@AccessibilityKeepAliveService)) {
                GuideAccessibilityLifecycleLog.record(this@AccessibilityKeepAliveService, "keepalive:permission_disabled")
                stopSelf()
                return
            }

            val connected = GuideAccessibilityService.isConnected()
            if (lastConnected != connected) {
                lastConnected = connected
                GuideAccessibilityLifecycleLog.record(
                    this@AccessibilityKeepAliveService,
                    if (connected) "keepalive:accessibility_connected" else "keepalive:accessibility_disconnected"
                )
                notificationManager().notify(NOTIFICATION_ID, buildNotification(connected))
            }
            // Slow fallback only. The service callbacks and the recovery manager's own backoff
            // handle the normal path without a rapid background polling loop.
            handler.postDelayed(this, 60_000L)
        }
    }

    override fun onCreate() {
        super.onCreate()
        ensureNotificationChannel()
        startAsForeground()
        GuideAccessibilityLifecycleLog.record(
            this,
            "keepalive:onCreate pid=" + Process.myPid() + " pss_kb=" + android.os.Debug.getPss()
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!GuideAccessibilityService.isEnabled(this)) {
            GuideAccessibilityLifecycleLog.record(this, "keepalive:start_without_accessibility")
            stopSelf(startId)
            return START_NOT_STICKY
        }

        GuideAccessibilityLifecycleLog.record(this, "keepalive:onStartCommand")
        handler.removeCallbacks(monitor)
        handler.post(monitor)
        return START_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        GuideAccessibilityLifecycleLog.record(this, "keepalive:onTaskRemoved")
        // Deliberately keep the foreground service running after the launcher task is swiped away.
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        handler.removeCallbacks(monitor)
        GuideAccessibilityLifecycleLog.record(this, "keepalive:onDestroy")
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun startAsForeground() {
        val notification = buildNotification(GuideAccessibilityService.isConnected())
        if (android.os.Build.VERSION.SDK_INT >= 34) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun ensureNotificationChannel() {
        val manager = notificationManager()
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            "手机操作服务状态",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "显示指南无障碍服务的后台运行和连接状态"
            setShowBadge(false)
            lockscreenVisibility = Notification.VISIBILITY_PRIVATE
            enableVibration(false)
            setSound(null, null)
        }
        manager.createNotificationChannel(channel)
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
        output.appendLine("accessibility_service_process=" + context.packageName + ":a11y")
        output.appendLine("service_instance_state=see a11y lifecycle entries below")
        output.appendLine("diagnostic_export_process_pid=" + Process.myPid())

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
