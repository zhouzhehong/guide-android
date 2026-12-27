package app.guide.assistant.model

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
import androidx.compose.runtime.mutableFloatStateOf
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
    var downloading by remember { mutableStateOf(false) }
    var progress by remember { mutableFloatStateOf(0f) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        installed = withContext(Dispatchers.IO) { installer.isInstalled() }
        checking = false
    }

    val ink = Color(0xFF242522)
    val muted = Color(0xFF777873)
    val accent = Color(0xFFE9783D)

    AlertDialog(
        onDismissRequest = { if (!downloading) onDismiss() },
        title = {
            Text("Qwen3.5-4B-MNN", color = ink, fontWeight = FontWeight.SemiBold, fontSize = 19.sp)
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    if (isChinese) "阿里 MNN 官方适配 · ModelScope" else "Official MNN conversion · ModelScope",
                    color = accent, fontSize = 12.sp, fontWeight = FontWeight.Medium
                )
                Text(
                    if (isChinese) "完整模型文件约 2.85GB" else "Full model package · approximately 2.85 GB",
                    color = ink, fontSize = 14.sp, fontWeight = FontWeight.Medium
                )
                Text(
                    if (isChinese) "模型文件保存在指南的应用私有目录中，与 APK 安装包分开。下载期间请保持指南运行。下载完成后，发送第一条消息时会在本机加载模型。"
                    else "Model files are stored in Guide's private app storage, separate from the APK. Keep Guide open while downloading. The model is loaded locally when you send your first message.",
                    color = muted, fontSize = 13.sp, lineHeight = 20.sp
                )
                when {
                    checking -> Text(if (isChinese) "正在检查模型文件……" else "Checking model files…", color = muted, fontSize = 13.sp)
                    downloading -> {
                        Text(if (isChinese) "正在下载模型文件……" else "Downloading model files…", color = muted, fontSize = 13.sp)
                        LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth(), color = accent)
                        Text(String.format(Locale.ROOT, "%.1f%%", progress * 100f), color = muted, fontSize = 12.sp)
                    }
                    installed -> Text(
                        if (isChinese) "模型文件已下载并通过校验。首次对话时会自动加载本地模型。"
                        else "Model files are installed and verified. The local runtime will load them when you start a conversation.",
                        color = Color(0xFF39805E), fontSize = 13.sp, lineHeight = 19.sp
                    )
                    else -> Text(
                        if (isChinese) "尚未安装模型。" else "The model is not installed.",
                        color = muted, fontSize = 13.sp
                    )
                }
                errorMessage?.let { detail ->
                    Text(
                        (if (isChinese) "下载失败：" else "Download failed: ") + detail,
                        color = Color(0xFFB44E3C), fontSize = 12.sp, lineHeight = 18.sp
                    )
                }
            }
        },
        confirmButton = {
            if (!installed && !checking) {
                Button(
                    enabled = !downloading,
                    onClick = {
                        scope.launch {
                            downloading = true
                            errorMessage = null
                            try {
                                installer.install { downloaded, total ->
                                    progress = if (total > 0L) (downloaded.toDouble() / total.toDouble()).toFloat().coerceIn(0f, 1f) else 0f
                                }
                                installed = true
                            } catch (exception: Exception) {
                                errorMessage = exception.message
                                    ?.take(220)
                                    ?.ifBlank { null }
                                    ?: exception.javaClass.simpleName
                            } finally {
                                downloading = false
                            }
                        }
                    }
                ) { Text(if (isChinese) "下载模型" else "Download model") }
            } else if (installed && !downloading) {
                TextButton(onClick = {
                    onModelDeleting()
                    scope.launch {
                        installer.delete()
                        installed = false
                        progress = 0f
                    }
                }) { Text(if (isChinese) "删除模型" else "Delete model", color = Color(0xFFB44E3C)) }
            }
        },
        dismissButton = {
            TextButton(enabled = !downloading, onClick = onDismiss) {
                Text(if (isChinese) "关闭" else "Close", color = muted)
            }
        },
        containerColor = Color.White,
        shape = RoundedCornerShape(22.dp)
    )
}
