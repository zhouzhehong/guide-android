package app.guide.assistant.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
fun AccessibilitySetupScreen(onOpenSettings: () -> Unit) {
    val chinese = LocalConfiguration.current.locales[0].language.startsWith("zh")
    val background = Color(0xFFFAF9F6)
    val ink = Color(0xFF242522)
    val muted = Color(0xFF777873)
    val accent = Color(0xFFE9783D)

    Surface(Modifier.fillMaxSize(), color = background) {
        Column(
            Modifier.fillMaxSize().padding(horizontal = 26.dp, vertical = 30.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Column {
                Text("GUIDE · ACCESSIBILITY SETUP", color = accent, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(24.dp))
                Text(
                    if (chinese) "开启手机操作能力" else "Enable phone interaction",
                    color = ink, fontSize = 30.sp, lineHeight = 38.sp, fontWeight = FontWeight.SemiBold
                )
                Spacer(Modifier.height(14.dp))
                Text(
                    if (chinese) {
                        "进入指南之前，需要你亲自在 Android 系统设置中启用“指南手机操作服务”。这是 Android 对无障碍服务的系统要求，应用不能替你打开。"
                    } else {
                        "Before entering Guide, enable Guide phone interaction service yourself in Android Settings. Android requires the user to turn on accessibility services manually."
                    },
                    color = muted, fontSize = 14.sp, lineHeight = 23.sp
                )
                Spacer(Modifier.height(26.dp))
                Text(if (chinese) "启用后，指南可以：" else "When enabled, Guide can:", color = ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(12.dp))
                SetupBullet(if (chinese) "读取前台应用主动暴露的界面节点、文字和控件状态。" else "Read accessible interface nodes, text and control states exposed by the foreground app.", muted)
                SetupBullet(if (chinese) "在你提出操作指令时，执行受限制的点击、滚动和文本输入。" else "Perform limited taps, scrolling and text entry when you request an action.", muted)
                SetupBullet(if (chinese) "仅在节点信息不足时使用临时截图备用通道；截图在内存中处理，不保存为图片文件。" else "Use a temporary in-memory screenshot fallback only when node data is insufficient; screenshots are not saved as image files.", muted)
                Spacer(Modifier.height(18.dp))
                Text(
                    if (chinese) "此服务具有读取其他应用界面内容和执行部分界面操作的能力。请只在你信任并理解其用途时启用。你可以随时在系统设置中关闭。"
                    else "This service can read interface content from other apps and perform certain interface actions. Enable it only if you understand and trust this capability. You can turn it off in Settings at any time.",
                    color = muted, fontSize = 12.sp, lineHeight = 19.sp
                )
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Button(
                    onClick = onOpenSettings,
                    modifier = Modifier.fillMaxWidth().height(54.dp),
                    shape = RoundedCornerShape(16.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = ink)
                ) {
                    Text(if (chinese) "前往系统设置开启无障碍" else "Open Accessibility Settings", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                }
                Spacer(Modifier.height(12.dp))
                Text(
                    if (chinese) "开启后返回指南，应用会自动检查状态。" else "Return to Guide after enabling; the app will check the service automatically.",
                    color = muted, fontSize = 11.sp
                )
            }
        }
    }
}

@Composable
private fun SetupBullet(text: String, color: Color) {
    androidx.compose.foundation.layout.Row(
        Modifier.fillMaxWidth().padding(vertical = 7.dp),
        verticalAlignment = Alignment.Top
    ) {
        Text("•", color = Color(0xFFE9783D), fontSize = 16.sp, modifier = Modifier.padding(end = 10.dp))
        Text(text, color = color, fontSize = 13.sp, lineHeight = 20.sp)
    }
}
