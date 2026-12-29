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
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Edit
import androidx.compose.ui.res.painterResource
import app.guide.assistant.R
import app.guide.assistant.chat.ChatSession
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
import androidx.compose.ui.draw.drawBehind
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
private val GuideLine = Color(0xFF202124)
private val GuideSoft = Color(0xFFF4F5F6)
private val GuideWhite = Color.White

enum class ConversationProcessStatus {
    THINKING,
    COMPLETE,
    FAILED
}

sealed interface ThoughtTimelineItem {
    data class Thought(val text: String) : ThoughtTimelineItem
    data class ToolStep(val event: ToolExecutionEvent) : ThoughtTimelineItem
}

data class ConversationMessage(
    val id: Long,
    val fromUser: Boolean,
    val text: String,
    val processStatus: ConversationProcessStatus? = null,
    val processSummary: String = "",
    val decisionSummary: String = "",
    val toolEvents: List<ToolExecutionEvent> = emptyList(),
    val thinkingText: String = "",
    val showThinking: Boolean = true,
    val thinkingFinishedTime: Long = -1L,
    val timeline: List<ThoughtTimelineItem> = emptyList()
)

@Composable
internal fun GuideTopBar(
    onOpenSidebar: () -> Unit,
    onNewChat: () -> Unit,
    title: String = "指南"
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(56.dp)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        GuideFluidSurface(
            onClick = onOpenSidebar,
            modifier = Modifier.size(42.dp),
            shape = CircleShape,
            color = Color.Transparent,
            border = null,
            shadowElevation = 0.dp
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(Icons.Filled.Menu, contentDescription = "打开聊天记录", tint = GuideInk, modifier = Modifier.size(21.dp))
            }
        }
        Row(
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            Text(title, color = GuideInk, fontSize = 17.sp, fontWeight = FontWeight.Medium)
            Spacer(Modifier.width(4.dp))
            Text("⌄", color = GuideMuted, fontSize = 17.sp)
        }
        GuideFluidSurface(
            onClick = onNewChat,
            modifier = Modifier.size(42.dp),
            shape = CircleShape,
            color = Color.Transparent,
            border = null,
            shadowElevation = 0.dp
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(Icons.Filled.Edit, contentDescription = "新建对话", tint = GuideInk, modifier = Modifier.size(19.dp))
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
            "有什么可以帮忙的？",
            color = GuideInk,
            fontSize = 27.sp,
            lineHeight = 36.sp,
            fontWeight = FontWeight.Medium,
            letterSpacing = (-0.5).sp
        )
        Spacer(Modifier.height(23.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
            SuggestionChip("帮我规划今天", "帮我规划今天的安排", onSuggestion)
            SuggestionChip("解释一个概念", "用简单的方式解释一个复杂概念", onSuggestion)
        }
    }
}

@Composable
private fun SuggestionChip(label: String, prompt: String, onSuggestion: (String) -> Unit) {
    GuideFluidSurface(
        onClick = { onSuggestion(prompt) },
        shape = RoundedCornerShape(22.dp),
        color = Color(0xFFF4F4F4),
        border = null,
        shadowElevation = 0.dp
    ) {
        Text(label, modifier = Modifier.padding(horizontal = 14.dp, vertical = 11.dp), color = GuideInk, fontSize = 12.sp)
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
    onStop: () -> Unit,
    generating: Boolean
) {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 8.dp)
    ) {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(28.dp),
            color = Color(0xFFF4F4F4),
            border = null,
            shadowElevation = 0.dp
        ) {
            Column(
                Modifier.padding(start = 14.dp, end = 10.dp, top = 12.dp, bottom = 9.dp)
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
                                Text("向指南发送消息", color = GuideMuted, fontSize = 15.sp)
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
                        border = BorderStroke(0.75.dp, GuideLine),
                        shadowElevation = 1.dp
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(Icons.Filled.Add, contentDescription = "更多", tint = GuideInk, modifier = Modifier.size(19.dp))
                        }
                    }
                    Spacer(Modifier.width(9.dp))
                    GuideFluidSurface(
                        onClick = onModel,
                        shape = RoundedCornerShape(18.dp),
                        color = GuideWhite,
                        border = BorderStroke(0.75.dp, GuideLine),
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
                        border = BorderStroke(0.75.dp, GuideLine),
                        shadowElevation = 1.dp
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(painterResource(R.drawable.ic_mic_24), contentDescription = "语音输入", tint = GuideInk, modifier = Modifier.size(17.dp))
                        }
                    }
                    Spacer(Modifier.width(8.dp))
                    GuideFluidSurface(
                        onClick = if (generating) onStop else onSend,
                        enabled = generating || value.isNotBlank(),
                        modifier = Modifier.size(34.dp),
                        shape = CircleShape,
                        color = if (generating || value.isNotBlank()) GuideInk else Color(0xFFE7E8EA)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            if (generating) {
                                Text("■", color = GuideWhite, fontSize = 13.sp)
                            } else {
                                Icon(
                                    painterResource(R.drawable.ic_guide_arrow_up),
                                    contentDescription = "发送",
                                    tint = if (value.isNotBlank()) GuideWhite else GuideMuted,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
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
internal fun GuideMessageItem(
    message: ConversationMessage,
    thinkingExpanded: Boolean,
    onThinkingExpandedChange: (Boolean) -> Unit
) {
    if (message.fromUser) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            Surface(
                modifier = Modifier.fillMaxWidth(0.9f),
                shape = RoundedCornerShape(22.dp),
                color = Color(0xFFF4F4F4)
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
                ThinkingTimelineSection(
                    message = message,
                    expanded = thinkingExpanded,
                    onExpandedChange = onThinkingExpandedChange
                )
                Spacer(Modifier.height(8.dp))
            }
            GuideMarkdown(message.text)
        }
    }
}

@Composable
private fun ThinkingTimelineSection(
    message: ConversationMessage,
    expanded: Boolean,
    onExpandedChange: (Boolean) -> Unit
) {
    val isRunning = message.processStatus == ConversationProcessStatus.THINKING
    if (!message.showThinking ||
        (!isRunning && message.thinkingText.isBlank() && message.timeline.isEmpty())
    ) {
        return
    }

    val isThinking = isRunning && message.thinkingFinishedTime < 0L
    val isFailed = message.processStatus == ConversationProcessStatus.FAILED
    val elapsedLabel = if (message.thinkingFinishedTime >= 0L) {
        val seconds = message.thinkingFinishedTime / 1000.0
        "已思考（用时 ${String.format("%.1f", seconds)} 秒）"
    } else {
        "已思考"
    }
    val label = when {
        isFailed -> "处理未完成"
        isThinking -> "思考中..."
        else -> elapsedLabel
    }

    val timelineItems = message.timeline.ifEmpty {
        if (message.thinkingText.isNotBlank()) {
            listOf(ThoughtTimelineItem.Thought(message.thinkingText))
        } else {
            emptyList()
        }
    }

    Column(Modifier.fillMaxWidth()) {
        GuideFluidSurface(
            onClick = { onExpandedChange(!expanded) },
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
                if (isThinking) {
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
                Text(
                    label,
                    color = GuideMuted,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium
                )
                Spacer(Modifier.weight(1f))
                Icon(
                    painter = painterResource(
                        if (expanded) R.drawable.ic_guide_expand_less
                        else R.drawable.ic_guide_expand_more
                    ),
                    contentDescription = if (expanded) "收起思考过程" else "展开思考过程",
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
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 10.dp, top = 5.dp, bottom = 5.dp)
                    .drawBehind {
                        drawLine(
                            color = GuideMuted.copy(alpha = 0.35f),
                            start = Offset.Zero,
                            end = Offset(0f, size.height),
                            strokeWidth = 1.dp.toPx()
                        )
                    }
                    .padding(start = 12.dp),
                verticalArrangement = Arrangement.spacedBy(7.dp)
            ) {
                if (timelineItems.isEmpty() && isThinking) {
                    Text(
                        "正在接收思考过程…",
                        color = GuideMuted,
                        fontSize = 11.sp,
                        lineHeight = 17.sp
                    )
                }
                timelineItems.forEach { item ->
                    when (item) {
                        is ThoughtTimelineItem.Thought -> {
                            if (item.text.isNotBlank()) {
                                Text(
                                    item.text,
                                    color = GuideMuted,
                                    fontSize = 11.sp,
                                    lineHeight = 17.sp
                                )
                            }
                        }
                        is ThoughtTimelineItem.ToolStep -> ToolEventRow(item.event)
                    }
                }
                if (isRunning && timelineItems.isNotEmpty()) {
                    Text(
                        "仍在处理…",
                        color = GuideMuted,
                        fontSize = 10.sp
                    )
                }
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
internal fun GuideConversationSidebar(
    sessions: List<ChatSession>,
    selectedSessionId: String,
    searchOpen: Boolean,
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    onSelectSession: (String) -> Unit,
    onNewChat: () -> Unit,
    onToggleSearch: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier
) {
    val sessionsSnapshot = sessions.toList()
    val filtered = remember(sessionsSnapshot, searchQuery) {
        if (searchQuery.isBlank()) sessionsSnapshot
        else sessionsSnapshot.filter { session ->
            session.title.contains(searchQuery, ignoreCase = true) ||
                session.messages.any { it.text.contains(searchQuery, ignoreCase = true) }
        }
    }

    Column(
        modifier
            .fillMaxSize()
            .background(GuideWhite)
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .padding(start = 20.dp, end = 16.dp, top = 20.dp, bottom = 12.dp)
    ) {
        Text("聊天", color = GuideInk, fontSize = 25.sp, fontWeight = FontWeight.Medium)
        if (searchOpen) {
            Spacer(Modifier.height(14.dp))
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = GuideSoft
            ) {
                BasicTextField(
                    value = searchQuery,
                    onValueChange = onSearchQueryChange,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 15.dp, vertical = 12.dp),
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyMedium.copy(color = GuideInk, fontSize = 14.sp),
                    decorationBox = { inner ->
                        Box {
                            if (searchQuery.isEmpty()) Text("搜索聊天记录", color = GuideMuted, fontSize = 14.sp)
                            inner()
                        }
                    }
                )
            }
        }
        Spacer(Modifier.height(14.dp))
        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            if (filtered.isEmpty()) {
                item {
                    Text(
                        if (searchQuery.isBlank()) "还没有保存的对话" else "没有找到匹配的对话",
                        color = GuideMuted,
                        fontSize = 13.sp,
                        modifier = Modifier.padding(vertical = 18.dp, horizontal = 4.dp)
                    )
                }
            }
            items(filtered, key = { it.id }) { session ->
                val selected = session.id == selectedSessionId
                GuideFluidSurface(
                    onClick = { onSelectSession(session.id) },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(24.dp),
                    color = if (selected) GuideSoft else Color.Transparent,
                    border = null,
                    shadowElevation = 0.dp
                ) {
                    Text(
                        session.title.ifBlank { "新对话" },
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 13.dp),
                        color = GuideInk,
                        fontSize = 15.sp,
                        maxLines = 1
                    )
                }
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            GuideFluidSurface(
                onClick = onNewChat,
                modifier = Modifier.weight(1.15f).height(54.dp),
                shape = RoundedCornerShape(28.dp),
                color = Color(0xFF202124),
                border = null,
                shadowElevation = 0.dp
            ) {
                Row(
                    Modifier.fillMaxSize().padding(horizontal = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center
                ) {
                    Icon(Icons.Filled.Edit, contentDescription = null, tint = GuideWhite, modifier = Modifier.size(19.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("新建", color = GuideWhite, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                }
            }
            Surface(
                shape = RoundedCornerShape(28.dp),
                color = GuideSoft
            ) {
                Row(
                    Modifier.height(54.dp).padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    GuideFluidSurface(
                        onClick = onToggleSearch,
                        modifier = Modifier.size(46.dp),
                        shape = CircleShape,
                        color = Color.Transparent,
                        border = null,
                        shadowElevation = 0.dp
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(Icons.Filled.Search, contentDescription = "搜索", tint = GuideInk, modifier = Modifier.size(21.dp))
                        }
                    }
                    GuideFluidSurface(
                        onClick = onOpenSettings,
                        modifier = Modifier.size(46.dp),
                        shape = CircleShape,
                        color = Color.Transparent,
                        border = null,
                        shadowElevation = 0.dp
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(Icons.Filled.Settings, contentDescription = "设置", tint = GuideInk, modifier = Modifier.size(21.dp))
                        }
                    }
                }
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
    accessibilityStatusDetail: String = "",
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
                accessibilityStatusDetail.isNotBlank() -> accessibilityStatusDetail
                accessibilityConnected -> "服务已连接"
                accessibilityEnabled -> "系统已授权 · 服务未连接"
                else -> "尚未开启"
            },
            onAccessibilitySettings
        )
        SettingsRow(
            "通知与实时进度",
            if (notificationGranted) "通知已允许 · 可管理锁屏实时进度" else "统一管理应用通知和锁屏实时进度",
            onPermissions
        )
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
        shape = RoundedCornerShape(18.dp),
        color = Color(0xFFF6F6F6),
        border = null,
        shadowElevation = 0.dp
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
    shape: Shape = RoundedCornerShape(18.dp),
    color: Color = GuideWhite,
    border: BorderStroke? = BorderStroke(0.75.dp, GuideLine),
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
                shape = RoundedCornerShape(16.dp),
                color = GuideWhite,
                border = BorderStroke(0.75.dp, GuideLine),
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
        shape = RoundedCornerShape(24.dp)
    )
}
