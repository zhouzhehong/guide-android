package app.guide.assistant.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.Icon
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Settings
import androidx.compose.ui.res.painterResource
import app.guide.assistant.R
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import com.kyant.backdrop.Backdrop
import app.guide.assistant.ui.liquid.GuideLiquidBottomTabs
import app.guide.assistant.ui.liquid.LiquidBottomTab
import app.guide.assistant.system.ToolEventStatus
import app.guide.assistant.system.ToolExecutionEvent
import kotlinx.coroutines.flow.collect

private val GuideInk = Color(0xFF202124)
private val GuideMuted = Color(0xFF73777D)
private val GuideLine = Color(0xFFE7E8EB)
private val GuideSoft = Color(0xFFF4F5F6)
private val GuideWhite = Color.White

enum class ConversationProcessStatus {
    THINKING,
    COMPLETE,
    FAILED
}

data class ConversationMessage(
    val id: Long,
    val fromUser: Boolean,
    val text: String,
    val processStatus: ConversationProcessStatus? = null,
    val processSummary: String = "",
    val toolEvents: List<ToolExecutionEvent> = emptyList()
)

@Composable
internal fun GuideTopBar(
    modelLabel: String,
    onMenuModel: () -> Unit,
    onVoice: () -> Unit,
    onNewChat: () -> Unit,
    onOpenPermissions: () -> Unit,
    onExportDiagnostics: () -> Unit
) {
    var menuExpanded by rememberSaveable { mutableStateOf(false) }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(58.dp)
            .padding(horizontal = 18.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box {
            GuideFluidSurface(
                onClick = { menuExpanded = true },
                modifier = Modifier.size(38.dp),
                shape = CircleShape,
                color = GuideWhite,
                border = BorderStroke(1.dp, GuideLine),
                shadowElevation = 1.dp
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(Icons.Filled.Menu, contentDescription = "菜单", tint = GuideInk, modifier = Modifier.size(19.dp))
                }
            }
            DropdownMenu(
                expanded = menuExpanded,
                onDismissRequest = { menuExpanded = false }
            ) {
                DropdownMenuItem(
                    text = { Text("新建对话") },
                    onClick = {
                        menuExpanded = false
                        onNewChat()
                    }
                )
                DropdownMenuItem(
                    text = { Text("模型管理") },
                    onClick = {
                        menuExpanded = false
                        onMenuModel()
                    }
                )
                DropdownMenuItem(
                    text = { Text("权限设置") },
                    onClick = {
                        menuExpanded = false
                        onOpenPermissions()
                    }
                )
                DropdownMenuItem(
                    text = { Text("导出诊断信息") },
                    onClick = {
                        menuExpanded = false
                        onExportDiagnostics()
                    }
                )
            }
        }

        Spacer(Modifier.weight(1f))

        GuideFluidSurface(
            onClick = onMenuModel,
            shape = RoundedCornerShape(22.dp),
            color = GuideWhite,
            border = BorderStroke(1.dp, GuideLine),
            shadowElevation = 1.dp
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 13.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(7.dp)
            ) {
                Box(
                    Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(Color(0xFF9CA3AF))
                )
                Text(
                    modelLabel,
                    color = GuideMuted,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1
                )
                Icon(painterResource(R.drawable.ic_guide_expand_more), contentDescription = null, tint = GuideMuted, modifier = Modifier.size(16.dp))
            }
        }

        Spacer(Modifier.weight(1f))

        GuideFluidSurface(
            onClick = onVoice,
            modifier = Modifier.size(38.dp),
            shape = CircleShape,
            color = GuideWhite,
            border = BorderStroke(1.dp, GuideLine),
            shadowElevation = 1.dp
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(painterResource(R.drawable.ic_mic_24), contentDescription = "语音输入", tint = GuideInk, modifier = Modifier.size(18.dp))
            }
        }
    }
}

@Composable
internal fun GuideEmptyState(
    modifier: Modifier = Modifier,
    onSuggestion: (String) -> Unit
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Text(
            "有什么可以帮忙？",
            color = GuideInk,
            fontSize = 29.sp,
            lineHeight = 38.sp,
            fontWeight = FontWeight.Medium,
            letterSpacing = (-0.8).sp
        )
        Spacer(Modifier.height(9.dp))
        Text(
            "和指南聊聊，或让它帮你处理手机上的事情。",
            color = GuideInk,
            fontSize = 14.sp,
            lineHeight = 22.sp
        )
        Spacer(Modifier.height(27.dp))
        GuideFluidSurface(
            onClick = { onSuggestion("帮我规划今天的安排") },
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(18.dp),
            color = GuideWhite,
            border = BorderStroke(1.dp, GuideLine)
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 15.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("试着从这里开始", color = GuideInk, fontSize = 11.sp)
                    Text("帮我规划今天的安排", color = GuideInk, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                }
                Text("↗", color = GuideMuted, fontSize = 18.sp)
            }
        }
    }
}

@Composable
internal fun GuideComposer(
    value: String,
    onValueChange: (String) -> Unit,
    onSend: () -> Unit,
    onModel: () -> Unit,
    onMore: () -> Unit,
    onVoice: () -> Unit,
    generating: Boolean
) {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 9.dp)
    ) {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(27.dp),
            color = GuideWhite,
            border = BorderStroke(1.dp, Color(0xFFE1E3E6)),
            shadowElevation = 2.dp
        ) {
            Column(
                Modifier.padding(start = 16.dp, end = 10.dp, top = 13.dp, bottom = 8.dp)
            ) {
                BasicTextField(
                    value = value,
                    onValueChange = onValueChange,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 26.dp, max = 116.dp)
                        .padding(bottom = 10.dp),
                    minLines = 1,
                    maxLines = 5,
                    textStyle = MaterialTheme.typography.bodyLarge.copy(
                        color = GuideInk,
                        fontSize = 15.sp,
                        lineHeight = 23.sp
                    ),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = { if (!generating) onSend() }),
                    decorationBox = { innerTextField ->
                        Box {
                            if (value.isEmpty()) {
                                Text("发送消息给指南……", color = GuideInk, fontSize = 15.sp)
                            }
                            innerTextField()
                        }
                    }
                )

                Row(verticalAlignment = Alignment.CenterVertically) {
                    GuideFluidSurface(
                        onClick = onMore,
                        modifier = Modifier.size(32.dp),
                        shape = CircleShape,
                        color = GuideWhite,
                        border = BorderStroke(1.dp, GuideLine),
                        shadowElevation = 1.dp
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(Icons.Filled.Add, contentDescription = "更多", tint = GuideInk, modifier = Modifier.size(19.dp))
                        }
                    }
                    Spacer(Modifier.width(9.dp))
                    GuideFluidSurface(
                        onClick = onModel,
                        shape = RoundedCornerShape(15.dp),
                        color = GuideWhite,
                        border = BorderStroke(1.dp, GuideLine),
                        shadowElevation = 1.dp
                    ) {
                        Text(
                            "本地模型",
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                            color = GuideMuted,
                            fontSize = 11.sp
                        )
                    }
                    Spacer(Modifier.weight(1f))
                    GuideFluidSurface(
                        onClick = onVoice,
                        modifier = Modifier.size(32.dp),
                        shape = CircleShape,
                        color = GuideWhite,
                        border = BorderStroke(1.dp, GuideLine),
                        shadowElevation = 1.dp
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(painterResource(R.drawable.ic_mic_24), contentDescription = "语音输入", tint = GuideInk, modifier = Modifier.size(17.dp))
                        }
                    }
                    Spacer(Modifier.width(8.dp))
                    GuideFluidSurface(
                        onClick = onSend,
                        enabled = value.isNotBlank() && !generating,
                        modifier = Modifier.size(34.dp),
                        shape = CircleShape,
                        color = if (value.isNotBlank() && !generating) GuideInk else Color(0xFFE7E8EA)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                painterResource(R.drawable.ic_guide_arrow_up),
                                contentDescription = "发送",
                                tint = if (value.isNotBlank() && !generating) GuideWhite else GuideMuted,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }
        }
        Text(
            "指南会优先在本机处理请求。重要操作仍由你确认。",
            Modifier
                .fillMaxWidth()
                .padding(top = 7.dp, start = 5.dp),
            color = GuideInk,
            fontSize = 10.sp
        )
    }
}

@Composable
internal fun GuideMessageItem(message: ConversationMessage) {
    if (message.fromUser) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            Surface(
                modifier = Modifier.fillMaxWidth(0.9f),
                shape = RoundedCornerShape(20.dp),
                color = Color(0xFFF1F2F3)
            ) {
                Text(
                    message.text,
                    Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                    color = GuideInk,
                    fontSize = 15.sp,
                    lineHeight = 23.sp
                )
            }
        }
    } else {
        Column(Modifier.fillMaxWidth()) {
            if (message.processStatus != null) {
                ThinkingProcess(message)
                Spacer(Modifier.height(8.dp))
            }
            GuideMarkdown(message.text)
        }
    }
}

@Composable
private fun ThinkingProcess(message: ConversationMessage) {
    var expanded by rememberSaveable(message.id) { mutableStateOf(false) }
    val isRunning = message.processStatus == ConversationProcessStatus.THINKING
    val isFailed = message.processStatus == ConversationProcessStatus.FAILED
    val label = when {
        isRunning -> "思考中"
        isFailed -> "处理未完成"
        else -> "已思考"
    }

    Column(Modifier.fillMaxWidth()) {
        GuideFluidSurface(
            onClick = { expanded = !expanded },
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(10.dp),
            color = Color.Transparent,
            border = null,
            shadowElevation = 0.dp
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 6.dp, horizontal = 2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
            if (isRunning) {
                CircularProgressIndicator(
                    modifier = Modifier.size(14.dp),
                    color = GuideMuted,
                    strokeWidth = 1.6.dp
                )
            } else {
                Icon(
                    imageVector = if (isFailed) Icons.Filled.Warning else Icons.Filled.CheckCircle,
                    contentDescription = null,
                    tint = if (isFailed) Color(0xFFB45309) else GuideMuted,
                    modifier = Modifier.size(14.dp)
                )
            }
            Spacer(Modifier.width(8.dp))
            Text(label, color = GuideMuted, fontSize = 13.sp, fontWeight = FontWeight.Medium)
            if (message.toolEvents.isNotEmpty()) {
                Spacer(Modifier.width(8.dp))
                Text(
                    "${message.toolEvents.size} 项工具记录",
                    color = Color(0xFF969BA1),
                    fontSize = 11.sp
                )
            } else if (!isRunning) {
                Spacer(Modifier.width(8.dp))
                Text("查看处理过程", color = Color(0xFF969BA1), fontSize = 11.sp)
            }
            Spacer(Modifier.width(5.dp))
            Icon(
                painter = painterResource(if (expanded) R.drawable.ic_guide_expand_less else R.drawable.ic_guide_expand_more),
                contentDescription = if (expanded) "收起处理过程" else "展开处理过程",
                tint = Color(0xFF969BA1),
                modifier = Modifier.size(18.dp)
            )
        }
        }

        AnimatedVisibility(
            visible = expanded,
            enter = fadeIn() + expandVertically(),
            exit = fadeOut() + shrinkVertically()
        ) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(start = 1.dp, top = 5.dp, bottom = 5.dp)
            ) {
                Text("处理摘要", color = GuideInk, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(4.dp))
                Text(
                    message.processSummary.ifBlank {
                        if (isRunning) "本地模型正在处理你的请求。" else "本轮处理已结束。"
                    },
                    color = GuideInk,
                    fontSize = 12.sp,
                    lineHeight = 19.sp
                )
                Spacer(Modifier.height(10.dp))
                Text("工具调用记录", color = GuideInk, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(6.dp))
                if (message.toolEvents.isEmpty()) {
                    Text(
                        if (isRunning) "目前还没有发生工具调用。" else "本轮没有调用 Android 工具。",
                        color = GuideInk,
                        fontSize = 12.sp
                    )
                } else {
                    message.toolEvents.forEach { event ->
                        ToolEventRow(event)
                    }
                }
                Spacer(Modifier.height(3.dp))
                Text(
                    "这里只展示处理摘要和实际发生的工具调用。",
                    color = GuideInk,
                    fontSize = 10.sp
                )
            }
        }
    }
}

@Composable
private fun ToolEventRow(event: ToolExecutionEvent) {
    val statusText = when (event.status) {
        ToolEventStatus.RUNNING -> "执行中"
        ToolEventStatus.COMPLETED -> "已完成"
        ToolEventStatus.FAILED -> "未成功"
    }
    val statusColor = when (event.status) {
        ToolEventStatus.RUNNING -> Color(0xFF777D84)
        ToolEventStatus.COMPLETED -> Color(0xFF23845B)
        ToolEventStatus.FAILED -> Color(0xFFB45309)
    }

    Row(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 5.dp),
        verticalAlignment = Alignment.Top
    ) {
        Box(
            Modifier
                .padding(top = 5.dp)
                .size(7.dp)
                .clip(CircleShape)
                .background(statusColor)
        )
        Spacer(Modifier.width(9.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    event.toolName,
                    color = GuideInk,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium
                )
                Spacer(Modifier.width(7.dp))
                Text(statusText, color = statusColor, fontSize = 10.sp)
                event.durationMs?.let {
                    Spacer(Modifier.width(7.dp))
                    Text("${it} ms", color = GuideInk, fontSize = 10.sp)
                }
            }
            Text(event.purpose, color = GuideInk, fontSize = 11.sp, lineHeight = 16.sp)
            if (event.resultSummary.isNotBlank()) {
                Text(
                    event.resultSummary,
                    color = GuideInk,
                    fontSize = 11.sp,
                    lineHeight = 16.sp
                )
            }
        }
    }
}

@Composable
internal fun GuideBottomNavigation(
    backdrop: Backdrop,
    selectedTab: Int,
    onSelectTab: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    GuideLiquidBottomTabs(
        selectedTabIndex = { selectedTab },
        onTabSelected = onSelectTab,
        backdrop = backdrop,
        tabsCount = 2,
        modifier = modifier.width(220.dp).height(72.dp)
    ) {
        LiquidBottomTab(selected = selectedTab == 0, onClick = { onSelectTab(0) }) {
            Icon(Icons.Filled.Home, contentDescription = null, tint = GuideInk, modifier = Modifier.size(19.dp))
            Text("主页", color = GuideMuted, fontSize = 10.sp, fontWeight = FontWeight.Medium)
        }
        LiquidBottomTab(selected = selectedTab == 1, onClick = { onSelectTab(1) }) {
            Icon(Icons.Filled.Settings, contentDescription = null, tint = GuideInk, modifier = Modifier.size(19.dp))
            Text("设置", color = GuideMuted, fontSize = 10.sp, fontWeight = FontWeight.Medium)
        }
    }
}

@Composable
internal fun GuideSettingsScreen(
    modifier: Modifier = Modifier,
    modelLabel: String,
    accessibilityEnabled: Boolean,
    accessibilityConnected: Boolean,
    notificationGranted: Boolean,
    onModel: () -> Unit,
    onPermissions: () -> Unit,
    onAccessibilitySettings: () -> Unit,
    onDiagnostics: () -> Unit
) {
    Column(
        modifier
            .fillMaxSize()
            .padding(horizontal = 20.dp, vertical = 22.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("设置", color = GuideInk, fontSize = 27.sp, fontWeight = FontWeight.SemiBold)
        Text("管理模型、设备权限和应用信息。", color = GuideInk, fontSize = 13.sp)
        Spacer(Modifier.height(4.dp))
        SettingsRow("本地模型", modelLabel, onModel)
        SettingsRow(
            "无障碍服务",
            when {
                accessibilityConnected -> "已连接"
                accessibilityEnabled -> "系统已授权 · 服务未连接"
                else -> "尚未开启"
            },
            onAccessibilitySettings
        )
        SettingsRow(
            "通知权限",
            if (notificationGranted) "已允许" else "尚未允许",
            onPermissions
        )
        SettingsRow("权限初始化", "查看通知和设备权限状态", onPermissions)
        SettingsRow("诊断与日志", "查看并导出运行诊断信息", onDiagnostics)
        Spacer(Modifier.weight(1f))
        Text(
            "中文字体：苹方-简 Medium · 应用内置",
            color = GuideInk,
            fontSize = 11.sp,
            modifier = Modifier.align(Alignment.CenterHorizontally)
        )
    }
}

@Composable
private fun SettingsRow(
    title: String,
    subtitle: String,
    onClick: () -> Unit
) {
    GuideFluidSurface(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(17.dp),
        color = GuideWhite,
        border = BorderStroke(1.dp, GuideLine),
        shadowElevation = 1.dp
    ) {
        Row(
            Modifier.padding(horizontal = 15.dp, vertical = 15.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(title, color = GuideInk, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                Text(subtitle, color = GuideInk, fontSize = 11.sp)
            }
            Icon(painterResource(R.drawable.ic_guide_chevron_right), contentDescription = null, tint = GuideMuted, modifier = Modifier.size(18.dp))
        }
    }
}

@Composable
private fun GuideFluidSurface(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(16.dp),
    color: Color = GuideWhite,
    border: BorderStroke? = BorderStroke(1.dp, GuideLine),
    shadowElevation: Dp = 1.dp,
    enabled: Boolean = true,
    content: @Composable () -> Unit
) {
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val pressure by animateFloatAsState(
        targetValue = if (pressed) 1f else 0f,
        animationSpec = spring(dampingRatio = 0.58f, stiffness = 760f),
        label = "guide-fluid-pressure"
    )
    var pressOrigin by remember { mutableStateOf(Offset.Zero) }

    LaunchedEffect(interactionSource) {
        interactionSource.interactions.collect { interaction ->
            if (interaction is PressInteraction.Press) {
                pressOrigin = interaction.pressPosition
            }
        }
    }

    Surface(
        onClick = onClick,
        enabled = enabled,
        interactionSource = interactionSource,
        modifier = modifier
            .clip(shape)
            .graphicsLayer {
                scaleX = 1f - 0.018f * pressure
                scaleY = 1f - 0.042f * pressure
                translationY = 0.45.dp.toPx() * pressure
            }
            .drawWithContent {
                drawContent()
                if (pressure > 0.001f) {
                    val glowRadius = size.maxDimension * 0.85f
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                Color.White.copy(alpha = 0.16f * pressure),
                                Color(0xFFDDE3EA).copy(alpha = 0.07f * pressure),
                                Color.Transparent
                            ),
                            center = pressOrigin,
                            radius = glowRadius
                        ),
                        radius = glowRadius,
                        center = pressOrigin
                    )
                }
            },
        shape = shape,
        color = color,
        border = border,
        shadowElevation = shadowElevation * (1f - pressure * 0.35f)
    ) {
        content()
    }
}

@Composable
internal fun GuideInfoDialog(
    title: String,
    body: String,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title, color = GuideInk, fontWeight = FontWeight.SemiBold) },
        text = { Text(body, color = GuideInk, lineHeight = 22.sp) },
        confirmButton = {
            GuideFluidSurface(
                onClick = onDismiss,
                shape = RoundedCornerShape(14.dp),
                color = GuideWhite,
                border = BorderStroke(1.dp, GuideLine),
                shadowElevation = 1.dp
            ) {
                Text(
                    "知道了",
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 9.dp),
                    color = GuideMuted
                )
            }
        },
        containerColor = GuideWhite,
        shape = RoundedCornerShape(22.dp)
    )
}
