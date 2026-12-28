package app.guide.assistant.accessibility

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
internal fun AccessibilityRecoveryGrantDialog(
    onCopyCommand: () -> Unit,
    onDismiss: () -> Unit
) {
    val ink = Color(0xFF202020)
    val muted = Color(0xFF686868)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                "启用无障碍自动修复",
                color = ink,
                fontSize = 19.sp,
                fontWeight = FontWeight.SemiBold
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    "Android 不允许普通应用直接修改无障碍服务列表。需要通过 ADB 一次性授予安全设置权限；不需要 Root，也不需要之后一直连接电脑。",
                    color = muted,
                    fontSize = 13.sp,
                    lineHeight = 20.sp
                )
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    color = Color(0xFFF5F5F5),
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, Color(0xFFE5E5E5))
                ) {
                    Text(
                        ADB_COMMAND,
                        modifier = Modifier.padding(12.dp),
                        color = ink,
                        fontSize = 12.sp,
                        lineHeight = 18.sp
                    )
                }
                Text(
                    "在电脑终端连接手机后执行这条命令，再返回指南。授权后，指南只会修复仍保留在系统启用列表中的断开连接；你在系统设置里关闭指南无障碍服务时，它不会把服务重新打开。",
                    color = muted,
                    fontSize = 12.sp,
                    lineHeight = 19.sp
                )
                Text(
                    "撤销方式：adb shell pm revoke app.guide.assistant android.permission.WRITE_SECURE_SETTINGS",
                    color = muted,
                    fontSize = 11.sp,
                    lineHeight = 17.sp
                )
            }
        },
        confirmButton = {
            Button(
                onClick = onCopyCommand,
                colors = ButtonDefaults.buttonColors(containerColor = ink),
                shape = RoundedCornerShape(11.dp)
            ) {
                Text("复制 ADB 命令", color = Color.White)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("稍后", color = muted)
            }
        },
        containerColor = Color.White,
        shape = RoundedCornerShape(18.dp)
    )
}

internal const val ADB_COMMAND =
    "adb shell pm grant app.guide.assistant android.permission.WRITE_SECURE_SETTINGS"
