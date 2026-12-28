package app.guide.assistant.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
fun ColorOsBackgroundBehaviorDialog(
    onOpenSettings: () -> Unit,
    onConfigured: () -> Unit,
    onLater: () -> Unit
) {
    val chinese = LocalConfiguration.current.locales[0].language.startsWith("zh")
    val ink = Color(0xFF202020)
    val muted = Color(0xFF686868)
    val line = Color(0xFFE5E5E5)

    AlertDialog(
        onDismissRequest = onLater,
        title = {
            Text(
                if (chinese) "允许指南完全后台运行" else "Allow Guide to run freely in the background",
                color = ink,
                fontSize = 20.sp,
                lineHeight = 27.sp,
                fontWeight = FontWeight.SemiBold
            )
        },
        text = {
            Column(
                modifier = Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    if (chinese) {
                        "OPPO ColorOS 默认会智能管理应用后台行为。为了减少指南的无障碍服务被系统清理，建议将指南设为完全允许后台行为。"
                    } else {
                        "OPPO ColorOS may optimize background activity by default. Allowing Guide to run freely in the background can reduce interruptions to its accessibility service."
                    },
                    color = muted,
                    fontSize = 14.sp,
                    lineHeight = 21.sp
                )

                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    color = Color(0xFFF5F5F5),
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, line)
                ) {
                    Column(
                        Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Text(
                            if (chinese) "建议选择" else "Recommended setting",
                            color = muted,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium
                        )
                        Text(
                            if (chinese) "完全允许后台行为" else "Allow background activity without restriction",
                            color = ink,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            if (chinese) {
                                "不要选择「完全限制后台行为」。也建议不要继续使用「智能优化后台运行（推荐）」。"
                            } else {
                                "Avoid “Fully restrict background activity” and switch away from automatic background optimization."
                            },
                            color = muted,
                            fontSize = 12.sp,
                            lineHeight = 18.sp
                        )
                    }
                }

                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        if (chinese) "设置方法" else "How to set it",
                        color = ink,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        if (chinese) {
                            "1. 点「去设置」打开指南的应用信息。\n2. 进入「耗电管理」。如果这里没有该入口，可到「设置 → 电池 → 省电设置 → 应用耗电管理」，再找到「指南」。\n3. 选择「完全允许后台行为」，然后返回指南。"
                        } else {
                            "1. Tap Open settings to view Guide app info.\n2. Open Battery usage / App battery management. If it is not shown there, go to Settings > Battery > Power saving settings > App battery management, then select Guide.\n3. Select Allow background activity without restriction, then return to Guide."
                        },
                        color = muted,
                        fontSize = 12.sp,
                        lineHeight = 19.sp
                    )
                }

                Text(
                    if (chinese) {
                        "提示：允许完全后台行为可能增加耗电。ColorOS 不向普通应用开放此选项的可靠读取接口，指南无法自动替你修改或验证该档位。"
                    } else {
                        "Note: unrestricted background activity may use more battery. ColorOS does not expose a reliable public API for Guide to read or change this setting."
                    },
                    color = muted,
                    fontSize = 11.sp,
                    lineHeight = 17.sp
                )
            }
        },
        confirmButton = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Button(
                    onClick = onOpenSettings,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = ink,
                        contentColor = Color.White
                    )
                ) {
                    Text(if (chinese) "去设置" else "Open settings")
                }
                TextButton(
                    onClick = onConfigured,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        if (chinese) "我已设置完成" else "I've completed the setting",
                        color = ink
                    )
                }
                TextButton(
                    onClick = onLater,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(if (chinese) "稍后提醒" else "Remind me later", color = muted)
                }
            }
        },
        containerColor = Color.White,
        shape = RoundedCornerShape(20.dp)
    )
}
