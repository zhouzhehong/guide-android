package app.guide.assistant.security

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.guide.assistant.R
import java.util.Locale

@Composable
fun PreflightLoadingScreen() {
    val zh = LocalConfiguration.current.locales[0].language.startsWith("zh")
    Surface(Modifier.fillMaxSize(), color = Color(0xFFFAF9F6)) {
        Column(
            Modifier.fillMaxSize().padding(28.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            CircularProgressIndicator(color = Color(0xFFE9783D))
            Spacer(Modifier.height(20.dp))
            Text(
                if (zh) "正在检查设备" else "Checking this device",
                color = Color(0xFF242522), fontSize = 19.sp, fontWeight = FontWeight.SemiBold
            )
            Spacer(Modifier.height(8.dp))
            Text(
                if (zh) "正在检查运行内存和设备完整性。" else "Checking memory capacity and device integrity.",
                color = Color(0xFF777873), fontSize = 14.sp
            )
        }
    }
}

@Composable
fun DeviceGateScreen(result: DevicePreflightResult) {
    val zh = LocalConfiguration.current.locales[0].language.startsWith("zh")
    val ram = result.totalRamBytes?.let {
        String.format(Locale.ROOT, "%.1f GB", it / 1_000_000_000.0)
    } ?: if (zh) "无法读取" else "Unavailable"

    Surface(Modifier.fillMaxSize(), color = Color(0xFFFAF9F6)) {
        Column(
            Modifier.fillMaxSize().padding(horizontal = 26.dp, vertical = 34.dp),
            verticalArrangement = Arrangement.Center
        ) {
            Text(
                if (zh) "指南 · 设备兼容性检查" else "GUIDE · DEVICE COMPATIBILITY",
                color = Color(0xFFE9783D), fontSize = 13.sp, fontWeight = FontWeight.SemiBold
            )
            Spacer(Modifier.height(18.dp))
            Text(
                if (zh) "当前设备无法运行指南" else "This device cannot run Guide",
                color = Color(0xFF242522), fontSize = 29.sp, lineHeight = 36.sp,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(Modifier.height(12.dp))
            Text(
                if (zh) "指南要求 Android 17 或更高版本、至少 12GB 运行内存档位，以及可信的系统环境。"
                else "Guide requires Android 17 or later, the 12 GB RAM device tier, and a trusted system environment.",
                color = Color(0xFF777873), fontSize = 15.sp, lineHeight = 23.sp
            )
            Spacer(Modifier.height(24.dp))
            Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(18.dp), color = Color.White) {
                Column(Modifier.padding(18.dp)) {
                    Text(
                        if (zh) "系统报告的物理运行内存" else "System-reported physical memory",
                        color = Color(0xFF777873), fontSize = 12.sp
                    )
                    Spacer(Modifier.height(5.dp))
                    Text(ram, color = Color(0xFF242522), fontSize = 23.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(7.dp))
                    Text(
                        if (zh) "最低要求：12GB RAM 设备档位" else "Minimum: 12 GB RAM device tier",
                        color = Color(0xFF777873), fontSize = 13.sp
                    )
                }
            }
            Spacer(Modifier.height(20.dp))
            if (!result.ramReadable) {
                Text(
                    if (zh) "无法核实本机运行内存，已阻止启动。"
                    else "Memory could not be verified. Startup is blocked.",
                    color = Color(0xFF9A4938), fontSize = 14.sp, lineHeight = 22.sp
                )
                Spacer(Modifier.height(10.dp))
            } else if (!result.ramSupported) {
                Text(
                    if (zh) "本机运行内存不符合最低要求。请卸载指南，或更换至少具备 12GB 运行内存的设备。"
                    else "This device does not meet the minimum memory requirement. Please uninstall Guide or use a device with at least 12 GB RAM.",
                    color = Color(0xFF9A4938), fontSize = 14.sp, lineHeight = 22.sp
                )
                Spacer(Modifier.height(10.dp))
            }
            if (result.environmentRisk) {
                Text(
                    if (zh) "检测到 Root、隐藏 Root、系统修改或运行时 Hook 风险。指南不支持此类环境。"
                    else "A Root, hidden-Root, system-modification or runtime-hook risk was detected. This environment is not supported.",
                    color = Color(0xFF9A4938), fontSize = 14.sp, lineHeight = 22.sp
                )
                Spacer(Modifier.height(10.dp))
            }
            Spacer(Modifier.height(18.dp))
            Text(
                if (zh) "本地检测无法保证识别所有形式的 Root 隐藏。正式发布前仍需增加更强的平台完整性验证。"
                else "Local checks cannot guarantee detection of every Root-hiding technique. Stronger platform integrity verification is required before release.",
                color = Color(0xFF8A8983), fontSize = 12.sp, lineHeight = 19.sp
            )
        }
    }
}
