package app.guide.assistant.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
fun NotificationPermissionSetupScreen(
    notificationGranted: Boolean,
    liveUpdateGranted: Boolean,
    accessibilityConnected: Boolean,
    accessibilitySystemEnabled: Boolean,
    liveUpdateSettingsAvailable: Boolean,
    onRequestNotificationPermission: () -> Unit,
    onOpenNotificationSettings: () -> Unit,
    onOpenLiveUpdateSettings: () -> Unit,
    onOpenAccessibilitySettings: () -> Unit,
    onContinue: () -> Unit
) {
    val chinese = LocalConfiguration.current.locales[0].language.startsWith("zh")
    val canvas = Color.White
    val ink = Color(0xFF1F1F1F)
    val muted = Color(0xFF666666)
    val line = Color(0xFFE5E5E5)
    val accent = Color(0xFF555555)

    Surface(Modifier.fillMaxSize(), color = canvas) {
        Column(
            Modifier.fillMaxSize().padding(horizontal = 26.dp, vertical = 30.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Column {
                Text(
                    if (chinese) "GUIDE · NOTIFICATION SETUP" else "GUIDE · NOTIFICATION SETUP",
                    color = muted, fontSize = 11.sp, fontWeight = FontWeight.SemiBold
                )
                Spacer(Modifier.height(22.dp))
                Text(
                    if (chinese) "完成通知设置" else "Set up notifications",
                    color = ink, fontSize = 29.sp, lineHeight = 37.sp, fontWeight = FontWeight.SemiBold
                )
                Spacer(Modifier.height(12.dp))
                Text(
                    if (chinese) {
                        "无障碍授权已经保留。接下来开启通知和实时进度，指南下载大型模型时，即使切换应用或锁屏，也能在系统通知中查看下载状态。"
                    } else {
                        "Accessibility authorization is retained. Enable notifications and Live Updates so large model downloads can keep showing progress while you switch apps or lock the screen."
                    },
                    color = muted, fontSize = 14.sp, lineHeight = 22.sp
                )
                Spacer(Modifier.height(24.dp))

                PermissionRow(
                    title = if (chinese) "无障碍服务" else "Accessibility service",
                    detail = when {
                        accessibilityConnected -> {
                            if (chinese) "已启用并已连接" else "Enabled and connected"
                        }
                        accessibilitySystemEnabled -> {
                            if (chinese) "系统授权仍开启，但服务实例暂未连接；通常不需要重新开启。" else "System authorization is still enabled, but the service instance is disconnected. You normally do not need to enable it again."
                        }
                        else -> {
                            if (chinese) "指南记录到你此前已授权，但系统当前未确认开关处于开启状态。请检查系统设置。" else "Guide remembers a previous grant, but Android does not currently confirm that the switch is on. Check system settings."
                        }
                    },
                    granted = accessibilitySystemEnabled || accessibilityConnected,
                    ink = ink,
                    muted = muted,
                    line = line
                )
                PermissionRow(
                    title = if (chinese) "通知权限" else "Notification permission",
                    detail = if (notificationGranted) {
                        if (chinese) "已允许显示下载通知" else "Allowed"
                    } else {
                        if (chinese) "用于显示后台下载进度、完成和失败提醒" else "Required for background download progress and result alerts"
                    },
                    granted = notificationGranted,
                    ink = ink,
                    muted = muted,
                    line = line
                )
                PermissionRow(
                    title = if (chinese) "流体云 / 锁屏实时进度" else "Fluid Cloud / Lock-screen Live Updates",
                    detail = if (liveUpdateGranted) {
                        if (chinese) "系统已允许提升实时通知" else "Promoted notifications are allowed"
                    } else if (liveUpdateSettingsAvailable) {
                        if (chinese) "允许系统将下载进度显示为实时通知；ColorOS 是否进入流体云由系统决定。" else "Allows Android to promote download progress. ColorOS decides whether it appears in Fluid Cloud."
                    } else {
                        if (chinese) "当前系统没有提供独立的实时通知设置入口，普通通知仍可使用。" else "This system does not expose a separate Live Update setting; regular notifications remain available."
                    },
                    granted = liveUpdateGranted,
                    ink = ink,
                    muted = muted,
                    line = line
                )

                Spacer(Modifier.height(14.dp))
                if (!notificationGranted) {
                    Button(
                        onClick = onRequestNotificationPermission,
                        modifier = Modifier.fillMaxWidth().height(50.dp),
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = ink)
                    ) {
                        Text(
                            if (chinese) "申请通知权限" else "Allow notifications",
                            color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Medium
                        )
                    }
                    OutlinedButton(
                        onClick = onOpenNotificationSettings,
                        modifier = Modifier.fillMaxWidth().height(46.dp),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Text(
                            if (chinese) "打开应用通知设置" else "Open app notification settings",
                            color = ink, fontSize = 13.sp
                        )
                    }
                } else if (!liveUpdateGranted && liveUpdateSettingsAvailable) {
                    Button(
                        onClick = onOpenLiveUpdateSettings,
                        modifier = Modifier.fillMaxWidth().height(50.dp),
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = ink)
                    ) {
                        Text(
                            if (chinese) "开启实时进度权限" else "Enable Live Updates",
                            color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Medium
                        )
                    }
                } else {
                    Text(
                        if (chinese) "必要的通知权限已完成。普通进度通知可用；实时进度是否显示还取决于系统界面支持。" else "Notification setup is complete. Regular progress notifications are available; promoted presentation depends on system support.",
                        color = muted, fontSize = 13.sp, lineHeight = 20.sp
                    )
                }

                if (!accessibilityConnected) {
                    TextButton(onClick = onOpenAccessibilitySettings) {
                        Text(
                            if (chinese) "检查无障碍系统设置" else "Check accessibility settings",
                            color = accent
                        )
                    }
                }
            }

            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Button(
                    onClick = onContinue,
                    modifier = Modifier.fillMaxWidth().height(50.dp),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = ink)
                ) {
                    Text(
                        if (chinese) "继续使用指南" else "Continue to Guide",
                        color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Medium
                    )
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    if (chinese) "可以稍后从顶部“权限”入口继续设置。拒绝通知不会关闭无障碍服务。" else "You can finish this later from Permissions. Denying notifications does not disable accessibility.",
                    color = muted, fontSize = 11.sp
                )
            }
        }
    }
}

@Composable
private fun PermissionRow(
    title: String,
    detail: String,
    granted: Boolean,
    ink: Color,
    muted: Color,
    line: Color
) {
    Surface(
        modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp),
        color = Color.White,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, line)
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(title, color = ink, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                Text(detail, color = muted, fontSize = 11.sp, lineHeight = 17.sp)
            }
            Text(
                if (granted) "✓" else "○",
                color = if (granted) Color(0xFF39805E) else muted,
                fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold
            )
        }
    }
}
