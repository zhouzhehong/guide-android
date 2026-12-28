package app.guide.assistant.model

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Build
import app.guide.assistant.MainActivity
import java.util.Locale

object ModelDownloadNotifications {
    const val CHANNEL_ID = "guide_model_download"
    const val NOTIFICATION_ID = 3704

    fun ensureChannel(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return

        val channel = NotificationChannel(
            CHANNEL_ID,
            "模型下载进度",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "显示指南本地模型下载进度和结果"
            setShowBadge(false)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            enableVibration(false)
            setSound(null, null)
        }
        manager.createNotificationChannel(channel)
    }

    fun progress(context: Context, downloaded: Long, total: Long): Notification {
        val percent = if (total > 0L) {
            ((downloaded.toDouble() / total.toDouble()) * 100.0).toInt().coerceIn(0, 100)
        } else {
            0
        }
        val progressStyle = Notification.ProgressStyle()
            .addProgressSegment(Notification.ProgressStyle.Segment(100))
            .setProgress(percent)

        return Notification.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("指南正在下载模型")
            .setContentText(
                if (total > 0L) {
                    String.format(
                        Locale.ROOT,
                        "%d%% · %s / %s",
                        percent,
                        formatBytes(downloaded),
                        formatBytes(total)
                    )
                } else {
                    "正在连接 ModelScope…"
                }
            )
            .setShortCriticalText(if (total > 0L) "$percent%" else "下载中")
            .setCategory(Notification.CATEGORY_PROGRESS)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setContentIntent(openAppIntent(context))
            .setStyle(progressStyle)
            .setRequestPromotedOngoing(true)
            .build()
    }


    fun paused(context: Context, downloaded: Long, total: Long): Notification =
        Notification.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("模型下载已暂停")
            .setContentText(
                if (total > 0L) "已保留 \${formatBytes(downloaded)} / \${formatBytes(total)}，再次点击继续下载"
                else "再次打开指南后可以继续下载"
            )
            .setCategory(Notification.CATEGORY_STATUS)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setAutoCancel(false)
            .setContentIntent(openAppIntent(context))
            .build()

    fun completed(context: Context): Notification =
        Notification.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle("模型下载完成")
            .setContentText("Qwen3.5-4B-MNN 已下载并通过文件校验")
            .setCategory(Notification.CATEGORY_STATUS)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setAutoCancel(true)
            .setContentIntent(openAppIntent(context))
            .build()

    fun failed(context: Context, message: String): Notification =
        Notification.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_notify_error)
            .setContentTitle("模型下载未完成")
            .setContentText(message.take(180))
            .setStyle(Notification.BigTextStyle().bigText(message.take(500)))
            .setCategory(Notification.CATEGORY_ERROR)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setAutoCancel(true)
            .setContentIntent(openAppIntent(context))
            .build()

    private fun openAppIntent(context: Context): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        return PendingIntent.getActivity(
            context,
            3704,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun formatBytes(value: Long): String {
        val gib = value.toDouble() / (1024.0 * 1024.0 * 1024.0)
        return String.format(Locale.ROOT, "%.2f GB", gib)
    }
}
