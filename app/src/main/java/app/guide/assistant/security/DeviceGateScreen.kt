package app.guide.assistant.security

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.guide.assistant.R
import java.util.Locale

private val GateCanvas = Color(0xFFFAF9F6)
private val GateInk = Color(0xFF242522)
private val GateMuted = Color(0xFF777873)
private val GateAccent = Color(0xFFE9783D)
private val GateLine = Color(0xFFEAE8E2)

@Composable
fun PreflightLoadingScreen() {
    val zh = LocalConfiguration.current.locales[0].language.startsWith("zh")
    Surface(Modifier.fillMaxSize(), color = GateCanvas) {
        Column(
            Modifier.fillMaxSize().padding(28.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            CircularProgressIndicator(color = GateAccent)
            Spacer(Modifier.height(20.dp))
            Text(
                if (zh) "正在检查设备" else "Checking this device",
                color = GateInk, fontSize = 19.sp, fontWeight = FontWeight.SemiBold
            )
            Spacer(Modifier.height(8.dp))
            Text(
                if (zh) "正在检查运行内存和设备完整性。" else "Checking memory capacity and device integrity.",
                color = GateMuted, fontSize = 14.sp
            )
        }
    }
}

@Composable
fun DeviceGateScreen(result: DevicePreflightResult) {
    val zh = LocalConfiguration.current.locales[0].language.startsWith("zh")
    val context = LocalContext.current
    var showFullLog by remember { mutableStateOf(false) }
    val advertisedRam = formatGb(result.advertisedRamBytes, zh)
    val kernelRam = formatGb(result.kernelVisibleRamBytes, zh)
    val environmentPassed = !result.environmentRisk

    Surface(Modifier.fillMaxSize(), color = GateCanvas) {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 28.dp),
            verticalArrangement = Arrangement.spacedBy(13.dp)
        ) {
            Text(
                if (zh) "指南 · 设备兼容性检查" else "GUIDE · DEVICE COMPATIBILITY",
                color = GateAccent, fontSize = 12.sp, fontWeight = FontWeight.SemiBold
            )
            Text(
                if (zh) "设备检查未通过" else "Device check did not pass",
                color = GateInk, fontSize = 28.sp, lineHeight = 35.sp, fontWeight = FontWeight.SemiBold
            )
            Text(
                if (zh) "下面列出了每一项实际检测结果。内核版本只用于诊断，不会单独导致拦截。" 
                else "Every check is listed below. Kernel version is diagnostic information only and does not independently block startup.",
                color = GateMuted, fontSize = 14.sp, lineHeight = 22.sp
            )

            Surface(
                Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(18.dp),
                color = Color.White,
                border = BorderStroke(1.dp, GateLine)
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(13.dp)) {
                    DiagnosticRow(
                        if (zh) "Android 系统" else "Android OS",
                        result.androidRelease + " · API " + result.apiLevel + " / " + result.apiLevelFull,
                        result.apiLevel >= 37
                    )
                    DiagnosticRow(
                        if (zh) "系统标称运行内存" else "Advertised RAM",
                        advertisedRam,
                        result.advertisedRamBytes?.let { it >= 12_000_000_000L }
                    )
                    DiagnosticRow(
                        if (zh) "内核可见运行内存（仅供诊断）" else "Kernel-visible RAM (diagnostic only)",
                        kernelRam,
                        null
                    )
                    DiagnosticRow(
                        if (zh) "12GB 内存档位判定" else "12 GB RAM tier",
                        if (result.ramSupported) {
                            if (zh) "通过" else "Pass"
                        } else {
                            if (zh) "未通过" else "Fail"
                        },
                        result.ramSupported
                    )
                    DiagnosticRow(
                        if (zh) "Linux 内核版本（仅记录）" else "Linux kernel (informational)",
                        result.kernelRelease,
                        null
                    )
                    DiagnosticRow(
                        if (zh) "Root / 系统修改 / Hook 指示器" else "Root / system modification / Hook indicators",
                        if (environmentPassed) {
                            if (zh) "未发现已知指示器" else "No known indicators found"
                        } else {
                            if (zh) "发现 " + result.riskFindings.size + " 项" else result.riskFindings.size.toString() + " finding(s)"
                        },
                        environmentPassed
                    )
                }
            }

            if (!result.ramReadable) {
                Text(
                    if (zh) "原因：Android 没有返回 advertisedMem 标称内存值，无法核实设备硬件内存档位。" else "Reason: Android did not return the advertisedMem value, so the device's retail RAM tier cannot be verified.",
                    color = Color(0xFF9A4938), fontSize = 13.sp, lineHeight = 20.sp
                )
            } else if (!result.ramSupported) {
                Text(
                    if (zh) "原因：Android advertisedMem 系统 API 报告的设备标称内存低于 12GB。内核可见内存不参与这项准入判断。" else "Reason: Android's advertisedMem API reports advertised device RAM below 12 GB. Kernel-visible memory is not used for this admission decision.",
                    color = Color(0xFF9A4938), fontSize = 13.sp, lineHeight = 20.sp
                )
            }

            if (result.environmentRisk) {
                Text(
                    if (zh) "环境检测命中项：" else "Environment findings:",
                    color = Color(0xFF9A4938), fontSize = 13.sp, fontWeight = FontWeight.SemiBold
                )
                result.riskFindings.forEach {
                    Text("• " + it, color = Color(0xFF9A4938), fontSize = 12.sp, lineHeight = 18.sp)
                }
            }

            Text(
                if (zh) "日志已自动保存到应用内部：files/logs/device-preflight.log。日志不会上传网络，也不会收集 IMEI、序列号、电话号码、账号、Wi-Fi MAC 或位置。" 
                else "The log is saved locally at files/logs/device-preflight.log. It is not uploaded and does not collect IMEI, serial number, phone number, account, Wi-Fi MAC or location.",
                color = GateMuted, fontSize = 11.sp, lineHeight = 17.sp
            )

            Button(
                onClick = {
                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    clipboard.setPrimaryClip(ClipData.newPlainText("Guide device diagnostics", result.diagnosticReport))
                    Toast.makeText(
                        context,
                        if (zh) "诊断日志已复制，可以粘贴给开发者" else "Diagnostic log copied",
                        Toast.LENGTH_LONG
                    ).show()
                },
                modifier = Modifier.fillMaxWidth().height(50.dp),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(containerColor = GateInk)
            ) {
                Text(
                    if (zh) "复制日志给开发者" else "Copy diagnostic log for developer",
                    color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Medium
                )
            }

            OutlinedButton(
                onClick = { showFullLog = !showFullLog },
                modifier = Modifier.fillMaxWidth().height(48.dp),
                shape = RoundedCornerShape(14.dp)
            ) {
                Text(
                    if (showFullLog) {
                        if (zh) "收起完整日志" else "Hide full log"
                    } else {
                        if (zh) "查看完整日志" else "View full log"
                    },
                    color = GateInk, fontSize = 13.sp
                )
            }
            if (showFullLog) {
                Surface(
                    Modifier.fillMaxWidth(),
                    color = Color.White,
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, GateLine)
                ) {
                    Text(
                        result.diagnosticReport.takeLast(18000),
                        Modifier.padding(13.dp),
                        color = GateInk,
                        fontSize = 10.sp,
                        lineHeight = 15.sp,
                        fontFamily = FontFamily.Monospace
                    )
                }
            }

            Text(
                if (zh) "本地 Root / Hook 检测属于启发式检查，无法保证识别所有隐藏方式。内核版本会记录供开发者分析，但不会因版本较旧而直接拒绝设备。" 
                else "Local Root/Hook checks are heuristic and cannot detect every hiding technique. The kernel version is logged for diagnosis and is not rejected merely for being older.",
                color = GateMuted, fontSize = 11.sp, lineHeight = 17.sp
            )
        }
    }
}

@Composable
private fun DiagnosticRow(title: String, value: String, passed: Boolean?) {
    val statusColor = when (passed) {
        true -> Color(0xFF31815B)
        false -> Color(0xFFB24D3C)
        null -> GateMuted
    }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(title, color = GateMuted, fontSize = 11.sp)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(value, color = GateInk, fontSize = 14.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
            if (passed != null) {
                Text(
                    if (passed) "✓" else "!",
                    color = statusColor,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }
}

private fun formatGb(value: Long?, zh: Boolean): String {
    if (value == null) return if (zh) "无法读取" else "Unavailable"
    return String.format(Locale.ROOT, "%.2f GB / %.2f GiB", value / 1_000_000_000.0, value / (1024.0 * 1024.0 * 1024.0))
}
