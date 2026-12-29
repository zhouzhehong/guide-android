package app.guide.assistant.notify

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock

/**
 * One ongoing, promoted progress notification while Guide is thinking or using phone tools.
 * Android/ColorOS decides whether it is rendered as a Live Update, island or ordinary notification.
 */
object GuideTaskProgressNotification {
    private const val CHANNEL_ID = "guide_live_task_v1"
    private const val NOTIFICATION_ID = 3711
    private const val MIN_POST_GAP_MS = 600L
    private const val PROMOTED_ONGOING_EXTRA = "android.requestPromotedOngoing"

    private val handler: Handler by lazy {
        Handler(HandlerThread("guide-live-progress").apply { start() }.looper)
    }

    @Volatile private var app: Context? = null
    @Volatile private var active = false
    @Volatile private var latestText = "正在处理请求…"
    @Volatile private var startedAt = 0L
    private var lastPostedAt = 0L

    private val postRunnable = Runnable { postLatest() }
    private val cancelRunnable = Runnable {
        active = false
        app?.getSystemService(NotificationManager::class.java)?.cancel(NOTIFICATION_ID)
    }

    fun start(context: Context, status: String = "正在思考…") {
        val ctx = context.applicationContext
        app = ctx
        handler.removeCallbacks(cancelRunnable)
        active = true
        latestText = status.take(120).ifBlank { "正在处理请求…" }
        if (startedAt == 0L) startedAt = SystemClock.elapsedRealtime()
        refresh(ctx, immediate = true)
    }

    fun update(context: Context, status: String) {
        app = context.applicationContext
        if (!active) start(context, status) else {
            latestText = status.take(120).ifBlank { "正在处理请求…" }
            refresh(context)
        }
    }

    fun stop(context: Context) {
        app = context.applicationContext
        active = false
        startedAt = 0L
        handler.removeCallbacks(postRunnable)
        handler.removeCallbacks(cancelRunnable)
        handler.post {
            runCatching {
                context.applicationContext
                    .getSystemService(NotificationManager::class.java)
                    ?.cancel(NOTIFICATION_ID)
            }
        }
    }

    /** Show a brief completed/stopped state before removing the ongoing notification. */
    fun finish(context: Context, status: String = "本轮已结束") {
        app = context.applicationContext
        active = true
        latestText = status.take(120).ifBlank { "本轮已结束" }
        handler.removeCallbacks(cancelRunnable)
        refresh(context, immediate = true)
        handler.postDelayed(cancelRunnable, 2_200L)
    }

    private fun refresh(context: Context, immediate: Boolean = false) {
        handler.removeCallbacks(postRunnable)
        val wait = if (immediate) 0L else
            (lastPostedAt + MIN_POST_GAP_MS - SystemClock.elapsedRealtime()).coerceAtLeast(0L)
        handler.postDelayed(postRunnable, wait)
    }

    private fun postLatest() {
        val ctx = app ?: return
        if (!active) return
        if (Build.VERSION.SDK_INT >= 33 &&
            ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return

        val manager = ctx.getSystemService(NotificationManager::class.java) ?: return
        if (!manager.areNotificationsEnabled()) return
        ensureChannel(manager)
        val channel = manager.getNotificationChannel(CHANNEL_ID) ?: return
        if (channel.importance == NotificationManager.IMPORTANCE_NONE) return

        val openApp = Intent().apply {
            component = ComponentName(ctx.packageName, ctx.packageName + ".MainActivity")
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val contentIntent = PendingIntent.getActivity(
            ctx,
            NOTIFICATION_ID,
            openApp,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val builder = Notification.Builder(ctx, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_manage)
            .setContentTitle("指南正在处理")
            .setContentText(latestText)
            .setCategory(Notification.CATEGORY_PROGRESS)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(true)
            .setWhen(System.currentTimeMillis() - (SystemClock.elapsedRealtime() - startedAt))
            .setUsesChronometer(true)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setContentIntent(contentIntent)
            .setTimeoutAfter(10 * 60_000L)
            .addExtras(Bundle().apply { putBoolean(PROMOTED_ONGOING_EXTRA, true) })

        if (Build.VERSION.SDK_INT >= 36) {
            builder
                .setStyle(
                    Notification.ProgressStyle()
                        .setProgressSegments(
                            listOf(Notification.ProgressStyle.Segment(1).setColor(Color.rgb(145, 158, 178)))
                        )
                        .setProgressIndeterminate(true)
                )
                .setShortCriticalText("处理中")
        } else {
            builder.setProgress(0, 0, true)
        }

        runCatching {
            manager.notify(NOTIFICATION_ID, builder.build())
            lastPostedAt = SystemClock.elapsedRealtime()
        }
    }

    private fun ensureChannel(manager: NotificationManager) {
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID,
                "任务实时进度",
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = "显示指南思考和手机操作的实时进度"
                setSound(null, null)
                enableVibration(false)
                setShowBadge(false)
                lockscreenVisibility = Notification.VISIBILITY_PRIVATE
            }
        )
    }
}
