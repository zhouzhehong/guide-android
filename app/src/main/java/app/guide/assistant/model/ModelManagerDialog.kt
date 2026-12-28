package app.guide.assistant.model

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.app.NotificationManager
import android.content.Intent
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

@Composable
fun ModelManagerDialog(onDismiss: () -> Unit, onModelDeleting: () -> Unit = {}) {
    val context = LocalContext.current
    val isChinese = LocalConfiguration.current.locales[0].language.startsWith("zh")
    val installer = remember { ModelScopeModelInstaller(context.applicationContext) }
    val scope = rememberCoroutineScope()

    var checking by remember { mutableStateOf(true) }
    var installed by remember { mutableStateOf(false) }
    var snapshot by remember { mutableStateOf(ModelDownloadStatus.read(context)) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var liveUpdateAllowed by remember { mutableStateOf(canPostLiveUpdates(context)) }

    fun enqueueDownload() {
        try {
            val result = ModelDownloadScheduler.enqueue(context)
            if (result == android.app.job.JobScheduler.RESULT_SUCCESS) {
                snapshot = ModelDownloadStatus.read(context)
                errorMessage = null
            } else {
                errorMessage = if (isChinese) "系统未能启动后台下载任务，请重试。" else "Android could not schedule the background download. Please retry."
            }
        } catch (exception: Exception) {
            errorMessage = exception.message?.take(200)
                ?: exception.javaClass.simpleName
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            enqueueDownload()
        } else {
            errorMessage = if (isChinese) {
                "需要允许“指南”发送通知，系统才能在后台显示下载进度。请在系统设置中开启通知权限。"
            } else {
                "Allow Guide to send notifications so Android can show background download progress."
            }
        }
    }

    fun requestNotificationPermissionAndStart() {
        if (Build.VERSION.SDK_INT >= 33 &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            enqueueDownload()
        }
    }

    LaunchedEffect(Unit) {
        installed = withContext(Dispatchers.IO) { installer.isInstalled() }
        snapshot = ModelDownloadStatus.read(context)
        checking = false

        while (!installed) {
            delay(800L)
            snapshot = ModelDownloadStatus.read(context)
            liveUpdateAllowed = canPostLiveUpdates(context)
            if (snapshot.status == ModelDownloadStatus.COMPLETED) {
                installed = withContext(Dispatchers.IO) { installer.isInstalled() }
            }
        }
    }

    val ink = Color(0xFF242424)
    val muted = Color(0xFF777777)
    val neutral = Color(0xFF555555)
    val active = snapshot.isActive

    val statusText = when (snapshot.status) {
        ModelDownloadStatus.QUEUED ->
            if (isChinese) "下载任务已交给 Android 系统，正在等待开始。" else "The download has been handed to Android and is waiting to start."
        ModelDownloadStatus.RUNNING ->
            if (isChinese) "正在后台下载。现在可以切换应用或锁屏，通知栏会持续显示进度。" else "Downloading in the background. You can switch apps or lock the screen; the notification keeps updating."
        ModelDownloadStatus.PAUSED ->
            if (isChinese) "下载暂时中断，已保留断点。点击继续下载时会从已有文件位置接着下载。" else "The transfer was interrupted. Partial files are kept and will resume when you continue."
        ModelDownloadStatus.FAILED ->
            if (isChinese) "上次下载未完成，已保留可续传的文件。点击“继续下载”重试。" else "The previous transfer did not finish. Downloaded data is kept; tap Continue to retry."
        else ->
            if (isChinese) "模型文件保存在指南的应用私有目录中，与 APK 安装包分开。下载完成后，模型会在本机加载。" else "Model files are stored in Guide's private app storage, separate from the APK, and loaded locally after download."
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text("Qwen3.5-4B-MNN", color = ink, fontWeight = FontWeight.SemiBold, fontSize = 19.sp)
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    if (isChinese) "阿里 MNN 官方适配 · ModelScope" else "Official MNN conversion · ModelScope",
                    color = neutral, fontSize = 12.sp, fontWeight = FontWeight.Medium
                )
                Text(
                    if (isChinese) "完整模型文件约 2.85GB" else "Full model package · approximately 2.85 GB",
                    color = ink, fontSize = 14.sp, fontWeight = FontWeight.Medium
                )
                Text(statusText, color = muted, fontSize = 13.sp, lineHeight = 20.sp)

                when {
                    checking -> Text(
                        if (isChinese) "正在检查模型文件……" else "Checking model files…",
                        color = muted,
                        fontSize = 13.sp
                    )
                    active -> {
                        LinearProgressIndicator(
                            progress = { snapshot.progress },
                            modifier = Modifier.fillMaxWidth(),
                            color = neutral
                        )
                        Text(
                            if (snapshot.totalBytes > 0L) {
                                String.format(Locale.ROOT, "%.1f%%", snapshot.progress * 100f)
                            } else {
                                if (isChinese) "正在准备下载…" else "Preparing download…"
                            },
                            color = muted,
                            fontSize = 12.sp
                        )
                    }
                    installed -> Text(
                        if (isChinese) "模型文件已下载并通过校验。首次对话时会自动加载本地模型。"
                        else "Model files are installed and verified. The local runtime will load them when you start a conversation.",
                        color = Color(0xFF39805E), fontSize = 13.sp, lineHeight = 19.sp
                    )
                    snapshot.status == ModelDownloadStatus.FAILED -> {
                        Text(
                            (if (isChinese) "上次失败：" else "Last error: ") + (snapshot.error ?: "Unknown error"),
                            color = Color(0xFFB44E3C), fontSize = 12.sp, lineHeight = 18.sp
                        )
                    }
                }

                errorMessage?.let { detail ->
                    Text(
                        detail,
                        color = Color(0xFFB44E3C), fontSize = 12.sp, lineHeight = 18.sp
                    )
                }

                if (Build.VERSION.SDK_INT >= 36 && !liveUpdateAllowed) {
                    Text(
                        if (isChinese) "通知栏进度仍可显示。开启系统“实时通知”权限后，才可申请显示锁屏实时卡片和状态栏胶囊。"
                        else "Progress remains available in notifications. Enable Live Updates to allow lock-screen cards and status-bar chips.",
                        color = muted,
                        fontSize = 12.sp,
                        lineHeight = 18.sp
                    )
                    TextButton(onClick = {
                        val intent = Intent(Settings.ACTION_APP_NOTIFICATION_PROMOTION_SETTINGS).apply {
                            putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                        }
                        runCatching { context.startActivity(intent) }.onFailure {
                            context.startActivity(
                                Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                                    putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                                }
                            )
                        }
                    }) {
                        Text(
                            if (isChinese) "开启锁屏实时通知" else "Enable Live Updates",
                            color = neutral
                        )
                    }
                }
            }
        },
        confirmButton = {
            if (!installed && !checking) {
                if (active) {
                    Button(enabled = false, onClick = {}) {
                        Text(if (isChinese) "后台下载中" else "Downloading")
                    }
                } else {
                    Button(onClick = { requestNotificationPermissionAndStart() }) {
                        Text(
                            if (
                                snapshot.status == ModelDownloadStatus.PAUSED ||
                                snapshot.status == ModelDownloadStatus.FAILED
                            ) {
                                if (isChinese) "继续下载" else "Continue download"
                            } else {
                                if (isChinese) "下载模型" else "Download model"
                            }
                        )
                    }
                }
            } else if (installed && !active && !checking) {
                TextButton(onClick = {
                    onModelDeleting()
                    scope.launch {
                        installer.delete()
                        ModelDownloadStatus.write(context, ModelDownloadStatus.IDLE)
                        installed = false
                        snapshot = ModelDownloadStatus.read(context)
                    }
                }) {
                    Text(if (isChinese) "删除模型" else "Delete model", color = Color(0xFFB44E3C))
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(if (isChinese) "关闭" else "Close", color = muted)
            }
        },
        containerColor = Color.White,
        shape = RoundedCornerShape(22.dp)
    )
}


private fun canPostLiveUpdates(context: android.content.Context): Boolean {
    if (Build.VERSION.SDK_INT < 36) return false
    return context.getSystemService(NotificationManager::class.java)
        ?.canPostPromotedNotifications() == true
}
