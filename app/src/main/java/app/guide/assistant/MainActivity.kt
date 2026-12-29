package app.guide.assistant

import android.Manifest
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Typography
import androidx.compose.material3.lightColorScheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.guide.assistant.accessibility.AccessibilityKeepAliveService
import app.guide.assistant.accessibility.GuideAccessibilityBridgeClient
import app.guide.assistant.accessibility.GuideAccessibilityLifecycleLog
import app.guide.assistant.accessibility.GuideAccessibilityService
import app.guide.assistant.chat.ChatHistoryStore
import app.guide.assistant.chat.ChatSession
import app.guide.assistant.model.ModelManagerDialog
import app.guide.assistant.notify.GuideTaskProgressNotification
import app.guide.assistant.model.ModelScopeModelInstaller
import app.guide.assistant.model.MnnLocalEngine
import app.guide.assistant.model.ThinkStreamProcessor
import app.guide.assistant.security.DeviceGateScreen
import app.guide.assistant.security.DevicePreflight
import app.guide.assistant.security.PreflightLoadingScreen
import app.guide.assistant.system.GuideActionDispatcher
import app.guide.assistant.ui.AccessibilitySetupScreen
import app.guide.assistant.ui.ConversationMessage
import app.guide.assistant.ui.ConversationProcessStatus
import app.guide.assistant.ui.GuideBottomNavigation
import app.guide.assistant.ui.GuideComposer
import app.guide.assistant.ui.GuideEmptyState
import app.guide.assistant.ui.GuideInfoDialog
import app.guide.assistant.ui.GuideMessageItem
import app.guide.assistant.ui.GuideConversationSidebar
import app.guide.assistant.ui.ThoughtTimelineItem
import app.guide.assistant.ui.GuideSettingsScreen
import app.guide.assistant.ui.GuideTopBar
import app.guide.assistant.ui.NotificationPermissionSetupScreen
import app.guide.assistant.system.ToolExecutionEvent
import app.guide.assistant.system.ToolEventStatus
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

private val GuideBackground = Color(0xFFFFFFFF)
private val GuideForeground = Color(0xFF202124)
private val GuideSecondary = Color(0xFF73777D)
private const val MAX_RETAINED_MESSAGES = 100
private const val MAX_RETAINED_TOOL_EVENTS = 8
private val SensitiveFieldPattern = Regex("""(?i)(token|password|secret|key)=\S+""")
private val GuideFontFamily = FontFamily(Font(R.font.pingfangsc_medium))

class MainActivity : ComponentActivity() {
    private lateinit var accessibilityBridgeClient: GuideAccessibilityBridgeClient

    private val accessibilitySetupComplete = mutableStateOf<Boolean?>(null)
    private val accessibilitySystemEnabled = mutableStateOf(false)
    private val accessibilityCheckRequest = mutableIntStateOf(0)
    private val notificationGranted = mutableStateOf(false)
    private val liveUpdateGranted = mutableStateOf(false)

    private fun refreshPermissionStates() {
        val systemAccessibilityEnabled = GuideAccessibilityService.isEnabled(this)
        val onboardingPrefs = getSharedPreferences("guide_permission_setup", MODE_PRIVATE)
        if (systemAccessibilityEnabled) {
            onboardingPrefs.edit().putBoolean("accessibility_authorized_once", true).apply()
        }
        accessibilitySystemEnabled.value = systemAccessibilityEnabled
        accessibilitySetupComplete.value = systemAccessibilityEnabled ||
            onboardingPrefs.getBoolean("accessibility_authorized_once", false)

        val manager = getSystemService(NotificationManager::class.java)
        val runtimeNotificationPermission = Build.VERSION.SDK_INT < 33 ||
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        notificationGranted.value = runtimeNotificationPermission &&
            (manager?.areNotificationsEnabled() == true)
        liveUpdateGranted.value = Build.VERSION.SDK_INT < 36 ||
            runCatching { manager?.canPostPromotedNotifications() == true }.getOrDefault(false)
    }

    override fun onResume() {
        super.onResume()
        refreshPermissionStates()
        accessibilityCheckRequest.intValue++
        AccessibilityKeepAliveService.sync(this, accessibilitySystemEnabled.value)
        if (accessibilitySystemEnabled.value) {
            accessibilityBridgeClient.bind()
        } else {
            accessibilityBridgeClient.unbind()
        }
    }

    override fun onDestroy() {
        if (::accessibilityBridgeClient.isInitialized) accessibilityBridgeClient.close()
        super.onDestroy()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Keep a continuous white canvas behind the system bars, while keeping
        // interactive content within status-bar, cutout and navigation safe areas.
        WindowCompat.enableEdgeToEdge(window)
        if (Build.VERSION.SDK_INT >= 29) {
            window.isNavigationBarContrastEnforced = false
        }
        WindowInsetsControllerCompat(window, window.decorView).apply {
            isAppearanceLightStatusBars = true
            isAppearanceLightNavigationBars = true
        }
        accessibilityBridgeClient = GuideAccessibilityBridgeClient(this)
        GuideAccessibilityLifecycleLog.record(
            this,
            "main:onCreate pid=" + android.os.Process.myPid() +
                " pss_kb=" + android.os.Debug.getPss()
        )
        refreshPermissionStates()

        setContent {
            GuideTheme {
                var preflight by remember { mutableStateOf<app.guide.assistant.security.DevicePreflightResult?>(null) }
                LaunchedEffect(Unit) {
                    preflight = withContext(Dispatchers.IO) {
                        DevicePreflight.inspect(this@MainActivity)
                    }
                }

                when {
                    preflight == null -> PreflightLoadingScreen()
                    preflight?.allowed == false -> DeviceGateScreen(requireNotNull(preflight))
                    accessibilitySetupComplete.value == null -> PreflightLoadingScreen()
                    else -> GuideRoot(
                        accessibilitySetupComplete = accessibilitySetupComplete.value == true,
                        accessibilitySystemEnabled = accessibilitySystemEnabled.value,
                        accessibilityBridgeClient = accessibilityBridgeClient,
                        accessibilityCheckRequest = accessibilityCheckRequest.intValue,
                        notificationGranted = notificationGranted.value,
                        liveUpdateGranted = liveUpdateGranted.value,
                        onRefreshPermissionStates = ::refreshPermissionStates,
                        onOpenAccessibilitySettings = {
                            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                        },
                        onExportDiagnostics = {
                            val report = GuideAccessibilityLifecycleLog.export(this@MainActivity)
                            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(Intent.EXTRA_SUBJECT, "Guide 无障碍诊断信息")
                                putExtra(Intent.EXTRA_TEXT, report)
                            }
                            startActivity(Intent.createChooser(shareIntent, "导出诊断信息"))
                        }
                    )
                }
            }
        }
    }
}

private fun onOpenNotificationSettings(context: Context) {
    val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
        putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
    }
    runCatching { context.startActivity(intent) }
}

private fun isLiveUpdateSettingsAvailable(context: Context): Boolean {
    if (Build.VERSION.SDK_INT < 36) return false
    val intent = Intent(Settings.ACTION_APP_NOTIFICATION_PROMOTION_SETTINGS).apply {
        putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
    }
    return intent.resolveActivity(context.packageManager) != null
}

private fun onOpenLiveUpdateSettings(context: Context) {
    val promotionIntent = Intent(Settings.ACTION_APP_NOTIFICATION_PROMOTION_SETTINGS).apply {
        putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
    }
    val fallbackIntent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
        putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
    }
    val target = if (isLiveUpdateSettingsAvailable(context)) promotionIntent else fallbackIntent
    runCatching { context.startActivity(target) }.onFailure {
        runCatching { context.startActivity(fallbackIntent) }
    }
}

@Composable
private fun GuideTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = lightColorScheme(
            primary = GuideForeground,
            onPrimary = Color.White,
            background = GuideBackground,
            surface = GuideBackground,
            onBackground = GuideForeground,
            onSurface = GuideForeground,
            secondary = GuideSecondary
        ),
        typography = Typography().let { base ->
            base.copy(
                displayLarge = base.displayLarge.copy(fontFamily = GuideFontFamily),
                displayMedium = base.displayMedium.copy(fontFamily = GuideFontFamily),
                displaySmall = base.displaySmall.copy(fontFamily = GuideFontFamily),
                headlineLarge = base.headlineLarge.copy(fontFamily = GuideFontFamily),
                headlineMedium = base.headlineMedium.copy(fontFamily = GuideFontFamily),
                headlineSmall = base.headlineSmall.copy(fontFamily = GuideFontFamily),
                titleLarge = base.titleLarge.copy(fontFamily = GuideFontFamily),
                titleMedium = base.titleMedium.copy(fontFamily = GuideFontFamily),
                titleSmall = base.titleSmall.copy(fontFamily = GuideFontFamily),
                bodyLarge = base.bodyLarge.copy(fontFamily = GuideFontFamily),
                bodyMedium = base.bodyMedium.copy(fontFamily = GuideFontFamily),
                bodySmall = base.bodySmall.copy(fontFamily = GuideFontFamily),
                labelLarge = base.labelLarge.copy(fontFamily = GuideFontFamily),
                labelMedium = base.labelMedium.copy(fontFamily = GuideFontFamily),
                labelSmall = base.labelSmall.copy(fontFamily = GuideFontFamily)
            )
        },
        content = content
    )
}

@Composable
private fun GuideRoot(
    accessibilitySetupComplete: Boolean,
    accessibilitySystemEnabled: Boolean,
    accessibilityBridgeClient: GuideAccessibilityBridgeClient,
    accessibilityCheckRequest: Int,
    notificationGranted: Boolean,
    liveUpdateGranted: Boolean,
    onRefreshPermissionStates: () -> Unit,
    onOpenAccessibilitySettings: () -> Unit,
    onExportDiagnostics: () -> Unit
) {
    val activityContext = LocalContext.current
    val appContext = activityContext.applicationContext
    val onboardingPrefs = remember {
        activityContext.getSharedPreferences("guide_permission_setup", Context.MODE_PRIVATE)
    }

    var input by rememberSaveable { mutableStateOf("") }
    var showModel by remember { mutableStateOf(false) }
    var showPermissionSetup by rememberSaveable { mutableStateOf(false) }
    var permissionSetupDismissed by rememberSaveable {
        mutableStateOf(onboardingPrefs.getBoolean("permission_setup_dismissed", false))
    }
    var notificationPromptAttempted by rememberSaveable {
        mutableStateOf(onboardingPrefs.getBoolean("notification_prompt_attempted", false))
    }
    var accessibilityConnected by remember { mutableStateOf(false) }
    var accessibilityCapabilityStatus by remember { mutableStateOf("正在检查无障碍能力…") }
    var manualAccessibilityCheck by remember { mutableIntStateOf(0) }
    var selectedTab by rememberSaveable { mutableIntStateOf(0) }
    var showSidebar by rememberSaveable { mutableStateOf(false) }
    var sidebarSearchOpen by rememberSaveable { mutableStateOf(false) }
    var sidebarSearchQuery by rememberSaveable { mutableStateOf("") }
    var dialogTitle by remember { mutableStateOf<String?>(null) }
    var dialogBody by remember { mutableStateOf("") }
    val chatHistoryStore = remember { ChatHistoryStore(appContext) }
    val restoredSessions = remember { chatHistoryStore.load() }
    val sessions = remember {
        mutableStateListOf<ChatSession>().apply { addAll(restoredSessions) }
    }
    var activeSessionId by rememberSaveable {
        mutableStateOf(restoredSessions.firstOrNull()?.id.orEmpty())
    }
    val restoredActiveMessages = restoredSessions.firstOrNull { it.id == activeSessionId }?.messages.orEmpty()
    var nextMessageId by rememberSaveable {
        mutableLongStateOf((restoredSessions.flatMap { it.messages }.maxOfOrNull { it.id } ?: 0L) + 1L)
    }
    val messages = remember {
        mutableStateListOf<ConversationMessage>().apply { addAll(restoredActiveMessages) }
    }
    val thinkingExpansion = remember { mutableStateMapOf<Long, Boolean>() }
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val modelInstaller = remember { ModelScopeModelInstaller(appContext) }
    val engineState = remember { mutableStateOf<MnnLocalEngine?>(null) }
    val stopGenerationRequested = remember { AtomicBoolean(false) }
    val accessibilityGlowActive = remember { AtomicBoolean(false) }
    val actionDispatcher = remember(activityContext, accessibilityBridgeClient) {
        GuideActionDispatcher(activityContext, accessibilityBridgeClient)
    }
    var generating by remember { mutableStateOf(false) }
    val backdrop = rememberLayerBackdrop()
    val keyboardVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {
        onRefreshPermissionStates()
    }

    LaunchedEffect(
        accessibilitySetupComplete,
        accessibilitySystemEnabled,
        accessibilityCheckRequest,
        manualAccessibilityCheck
    ) {
        val status = if (accessibilitySetupComplete && accessibilitySystemEnabled) {
            accessibilityBridgeClient.getStatus()
        } else {
            null
        }
        accessibilityConnected = status?.let { it.connected && it.readableNodeCount > 0 } == true
        accessibilityCapabilityStatus = when {
            !accessibilitySetupComplete || !accessibilitySystemEnabled ->
                "无障碍尚未授权或已在系统设置中关闭。"
            status == null ->
                "暂时无法读取无障碍服务状态；请检查后重试。"
            !status.connected ->
                "系统仍保留无障碍授权，但服务实例尚未连接。"
            status.readableNodeCount <= 0 ->
                "服务已连接，但当前窗口没有读取到节点；截图只会作为最后备用方式。"
            !status.gesturesAvailable ->
                "节点读取正常（${status.readableNodeCount} 个节点），系统手势能力未报告可用；仍优先尝试节点动作。"
            else ->
                "节点读取正常（${status.readableNodeCount} 个节点），手势能力可用。"
        }
    }

    LaunchedEffect(accessibilitySetupComplete, notificationGranted, liveUpdateGranted, permissionSetupDismissed) {
        if (notificationGranted && liveUpdateGranted) {
            permissionSetupDismissed = true
            showPermissionSetup = false
            onboardingPrefs.edit().putBoolean("permission_setup_dismissed", true).apply()
        } else if (accessibilitySetupComplete && !permissionSetupDismissed) {
            if (
                !notificationGranted &&
                Build.VERSION.SDK_INT >= 33 &&
                !notificationPromptAttempted
            ) {
                notificationPromptAttempted = true
                onboardingPrefs.edit().putBoolean("notification_prompt_attempted", true).apply()
                delay(350L)
                if (
                    activityContext.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                ) {
                    notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                } else {
                    onOpenNotificationSettings(activityContext)
                }
            }
        }
    }

    fun saveActiveSession() {
        if (messages.isEmpty()) return
        if (activeSessionId.isBlank()) activeSessionId = UUID.randomUUID().toString()
        val firstPrompt = messages.firstOrNull { it.fromUser }?.text.orEmpty()
        val session = ChatSession(
            id = activeSessionId,
            title = firstPrompt.lineSequence().firstOrNull()?.take(42)?.ifBlank { "新对话" } ?: "新对话",
            updatedAt = System.currentTimeMillis(),
            messages = messages.toList()
        )
        val index = sessions.indexOfFirst { it.id == session.id }
        if (index >= 0) sessions[index] = session else sessions.add(0, session)
        sessions.sortByDescending { it.updatedAt }
        chatHistoryStore.saveDebounced(sessions.toList())
    }

    fun beginNewChat() {
        if (generating) return
        saveActiveSession()
        messages.clear()
        thinkingExpansion.clear()
        input = ""
        activeSessionId = UUID.randomUUID().toString()
        selectedTab = 0
        showSidebar = false
        scope.launch { listState.scrollToItem(0) }
    }

    fun selectChatSession(sessionId: String) {
        if (generating || sessionId == activeSessionId) {
            showSidebar = false
            return
        }
        saveActiveSession()
        val session = sessions.firstOrNull { it.id == sessionId } ?: return
        activeSessionId = session.id
        messages.clear()
        messages.addAll(session.messages)
        thinkingExpansion.clear()
        input = ""
        selectedTab = 0
        showSidebar = false
        scope.launch { listState.scrollToItem(0) }
    }

    fun updateAssistantMessage(
        messageId: Long,
        transform: (ConversationMessage) -> ConversationMessage
    ) {
        val index = messages.indexOfFirst { it.id == messageId }
        if (index >= 0) {
            messages[index] = transform(messages[index])
            saveActiveSession()
            val status = messages[index].processSummary
            if (generating && status.isNotBlank()) {
                GuideTaskProgressNotification.update(activityContext, status)
            }
        }
    }

    fun createTimeline(
        thinkingText: String,
        toolEvents: List<ToolExecutionEvent>
    ): List<ThoughtTimelineItem> = buildList {
        if (thinkingText.isNotBlank()) {
            add(ThoughtTimelineItem.Thought(thinkingText))
        }
        toolEvents.forEach { add(ThoughtTimelineItem.ToolStep(it)) }
    }

    DisposableEffect(Unit) {
        onDispose {
            saveActiveSession()
            chatHistoryStore.flush()
            engineState.value?.close()
            engineState.value = null
        }
    }

    fun appendToolEvent(messageId: Long, event: ToolExecutionEvent) {
        updateAssistantMessage(messageId) { current ->
            val existingIndex = current.toolEvents.indexOfFirst { it.id == event.id }
            val updatedEvents = (if (existingIndex < 0) {
                current.toolEvents + event
            } else {
                current.toolEvents.toMutableList().also { it[existingIndex] = event }
            }).takeLast(MAX_RETAINED_TOOL_EVENTS)
            current.copy(
                toolEvents = updatedEvents,
                timeline = createTimeline(current.thinkingText, updatedEvents),
                processSummary = if (event.status == ToolEventStatus.RUNNING) {
                    "模型正在执行与请求相关的手机操作。"
                } else {
                    "模型已完成当前工具调用，正在整理结果。"
                }
            )
        }
    }

    fun send() {
        val userText = input.trim()
        if (userText.isEmpty() || generating || selectedTab != 0) return

        stopGenerationRequested.set(false)
        if (activeSessionId.isBlank()) activeSessionId = UUID.randomUUID().toString()
        input = ""
        while (messages.size > MAX_RETAINED_MESSAGES - 2) {
            messages.removeAt(0)
            if (messages.isNotEmpty()) messages.removeAt(0)
        }
        messages.add(ConversationMessage(nextMessageId++, true, userText))
        val assistantMessageId = nextMessageId++
        messages.add(
            ConversationMessage(
                id = assistantMessageId,
                fromUser = false,
                text = "",
                processStatus = ConversationProcessStatus.THINKING,
                processSummary = "本地模型正在分析你的请求。"
            )
        )
        generating = true
        saveActiveSession()
        GuideTaskProgressNotification.start(activityContext, "正在分析请求…")
        accessibilityGlowActive.set(false)

        scope.launch {
            try {
                if (!modelInstaller.isInstalled()) {
                    updateAssistantMessage(assistantMessageId) {
                        it.copy(
                            text = activityContext.getString(R.string.model_required_reply),
                            processStatus = ConversationProcessStatus.COMPLETE,
                            processSummary = "本轮尚未调用模型。"
                        )
                    }
                    showModel = true
                } else {
                    var activeEngine = engineState.value
                    if (activeEngine == null || !activeEngine.isReady) {
                        activeEngine = MnnLocalEngine(File(modelInstaller.modelDirectoryPath()))
                        activeEngine.load()
                        GuideAccessibilityLifecycleLog.record(
                            activityContext,
                            "main:mnn_loaded pid=" + android.os.Process.myPid() +
                                " pss_kb=" + android.os.Debug.getPss()
                        )
                        engineState.value = activeEngine
                    }

                    updateAssistantMessage(assistantMessageId) {
                        it.copy(processSummary = "正在分析请求并生成回答。")
                    }
                    val modelPrompt = actionDispatcher.promptWithLauncherInventory(userText)
                    val streamProcessor = ThinkStreamProcessor().apply { begin() }

                    // The native callback is synchronous so each chunk is separated and
                    // reflected in Compose before the next decode step proceeds. If Stop
                    // was tapped while the model was loading, do not start native decoding.
                    if (stopGenerationRequested.get()) {
                        streamProcessor.process(null)
                    } else {
                        activeEngine.generateStream(modelPrompt) { chunk ->
                            streamProcessor.process(chunk)
                            runBlocking(Dispatchers.Main.immediate) {
                                val thinkingText = streamProcessor.thinkingStringBuilder.toString()
                                val normalText = streamProcessor.normalStringBuilder.toString()
                                updateAssistantMessage(assistantMessageId) { current ->
                                    current.copy(
                                        text = normalText,
                                        thinkingText = thinkingText,
                                        thinkingFinishedTime = streamProcessor.thinkTimeMs,
                                        timeline = createTimeline(thinkingText, current.toolEvents),
                                        processSummary = if (
                                            streamProcessor.isThinking ||
                                            streamProcessor.hasPendingReasoningPrelude
                                        ) {
                                            "正在生成思考摘要。"
                                        } else {
                                            "正在生成最终回复。"
                                        }
                                    )
                                }
                            }
                            stopGenerationRequested.get()
                        }
                    }

                    val normalAnswer = streamProcessor.normalStringBuilder.toString()
                    val generationStopped = stopGenerationRequested.get() || activeEngine.wasGenerationStopped
                    val dispatched = if (generationStopped) {
                        null
                    } else {
                        actionDispatcher.dispatch(
                            normalAnswer,
                            activeEngine,
                            onToolEvent = { event ->
                                appendToolEvent(assistantMessageId, event)
                                if (event.toolName == "手机界面操作") {
                                    val shouldGlow = event.status == ToolEventStatus.RUNNING
                                    if (accessibilityGlowActive.getAndSet(shouldGlow) != shouldGlow) {
                                        scope.launch { accessibilityBridgeClient.setTaskGlow(shouldGlow) }
                                    }
                                }
                                updateAssistantMessage(assistantMessageId) { current ->
                                    current.copy(
                                        processSummary = if (event.status == ToolEventStatus.RUNNING) {
                                            "正在执行：" + event.toolName + "。"
                                        } else {
                                            "已完成：" + event.toolName + "，正在整理结果。"
                                        }
                                    )
                                }
                            },
                            onProcessSummary = { summary ->
                                updateAssistantMessage(assistantMessageId) { current ->
                                    current.copy(decisionSummary = summary)
                                }
                            }
                        )
                    }
                    val answer = when {
                        generationStopped -> normalAnswer.ifBlank { "已停止生成。" }
                        else -> dispatched ?: normalAnswer
                    }
                    updateAssistantMessage(assistantMessageId) {
                        val finalThinking = streamProcessor.thinkingStringBuilder.toString()
                        it.copy(
                            text = answer.ifBlank { "本地模型没有生成可显示的内容。" },
                            thinkingText = finalThinking,
                            thinkingFinishedTime = streamProcessor.thinkTimeMs,
                            timeline = createTimeline(finalThinking, it.toolEvents),
                            processStatus = ConversationProcessStatus.COMPLETE,
                            processSummary = when {
                                generationStopped -> "已按你的停止请求结束生成。"
                                it.toolEvents.isEmpty() -> "回答已生成，本轮没有调用 Android 工具。"
                                else -> "本轮处理已完成，已记录实际执行的 Android 工具调用。"
                            },
                            decisionSummary = it.decisionSummary.ifBlank {
                                when {
                                    generationStopped -> "生成已按你的请求停止。"
                                    it.toolEvents.isEmpty() -> "已理解你的请求，并由本地模型直接生成回答。"
                                    else -> "已根据请求选择并执行相应的 Android 操作。"
                                }
                            }
                        )
                    }
                }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                runCatching {
                    updateAssistantMessage(assistantMessageId) {
                        it.copy(
                            text = "本轮处理已取消。",
                            processStatus = ConversationProcessStatus.FAILED,
                            processSummary = "本轮处理已取消。"
                        )
                    }
                }
                throw cancelled
            } catch (error: Exception) {
                val detail = error.message
                    ?.replace(SensitiveFieldPattern, "$1=[已隐藏]")
                    ?.take(160)
                    ?.let { "：" + it }
                    .orEmpty()
                updateAssistantMessage(assistantMessageId) {
                    it.copy(
                        text = activityContext.getString(R.string.generation_error_prefix) + detail,
                        processStatus = ConversationProcessStatus.FAILED,
                        processSummary = "本轮处理未能完成。"
                    )
                }
                engineState.value?.close()
                engineState.value = null
            } finally {
                generating = false
                GuideTaskProgressNotification.finish(
                    activityContext,
                    if (stopGenerationRequested.get()) "已按请求停止" else "本轮已结束"
                )
                if (accessibilityGlowActive.getAndSet(false)) {
                    accessibilityBridgeClient.setTaskGlow(false)
                }
                saveActiveSession()
                if (messages.isNotEmpty()) listState.animateScrollToItem(messages.lastIndex)
            }
        }
    }

    if (!accessibilitySetupComplete) {
        AccessibilitySetupScreen(onOpenSettings = onOpenAccessibilitySettings)
        return
    }

    val showPermissionOnboarding = showPermissionSetup ||
        (!permissionSetupDismissed && (!notificationGranted || !liveUpdateGranted))
    if (showPermissionOnboarding) {
        NotificationPermissionSetupScreen(
            notificationGranted = notificationGranted,
            liveUpdateGranted = liveUpdateGranted,
            accessibilityConnected = accessibilityConnected,
            accessibilitySystemEnabled = accessibilitySystemEnabled,
            liveUpdateSettingsAvailable = isLiveUpdateSettingsAvailable(activityContext),
            onRequestNotificationPermission = {
                if (
                    Build.VERSION.SDK_INT >= 33 &&
                    activityContext.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                ) {
                    notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                } else {
                    onOpenNotificationSettings(activityContext)
                }
            },
            onOpenLiveUpdateSettings = { onOpenLiveUpdateSettings(activityContext) },
            onOpenAccessibilitySettings = onOpenAccessibilitySettings,
            onContinue = {
                permissionSetupDismissed = true
                showPermissionSetup = false
                onboardingPrefs.edit().putBoolean("permission_setup_dismissed", true).apply()
            }
        )
        return
    }

    val screenWidth = LocalConfiguration.current.screenWidthDp.dp
    val sidebarWidth = (screenWidth * 0.78f).coerceAtMost(420.dp)
    val drawerOffset by animateDpAsState(
        targetValue = if (showSidebar) sidebarWidth else 0.dp,
        animationSpec = spring(stiffness = 430f),
        label = "guide-sidebar-slide"
    )
    BackHandler(showSidebar) { showSidebar = false }

    Surface(
        Modifier
            .fillMaxSize()
            .graphicsLayer {
                translationX = drawerOffset.toPx()
                val progress = (drawerOffset.value / sidebarWidth.value).coerceIn(0f, 1f)
                scaleX = 1f - progress * 0.035f
                scaleY = 1f - progress * 0.02f
                shape = RoundedCornerShape(26.dp)
                clip = progress > 0f
            },
        color = GuideBackground
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .imePadding()
                .windowInsetsPadding(WindowInsets.safeDrawing)
        ) {
            Column(Modifier.fillMaxSize()) {
                GuideTopBar(
                    onOpenSidebar = {
                        saveActiveSession()
                        showSidebar = true
                    },
                    title = "指南"
                )

                if (selectedTab == 0) {
                    if (!accessibilityConnected) {
                        androidx.compose.foundation.layout.Row(
                            Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 20.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            androidx.compose.material3.Text(
                                accessibilityCapabilityStatus,
                                color = GuideForeground,
                                fontSize = 11.sp,
                                modifier = Modifier.weight(1f)
                            )
                            androidx.compose.material3.TextButton(onClick = {
                                onRefreshPermissionStates()
                                manualAccessibilityCheck++
                            }) {
                                androidx.compose.material3.Text("检查", color = GuideSecondary, fontSize = 11.sp)
                            }
                        }
                    }

                    if (messages.isEmpty()) {
                        GuideEmptyState(
                            modifier = Modifier.weight(1f),
                            onSuggestion = { input = it }
                        )
                    } else {
                        LazyColumn(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth(),
                            state = listState,
                            contentPadding = PaddingValues(
                                start = 20.dp,
                                end = 20.dp,
                                top = 20.dp,
                                bottom = 22.dp
                            ),
                            verticalArrangement = Arrangement.spacedBy(20.dp)
                        ) {
                            items(messages, key = { it.id }) { message ->
                                GuideMessageItem(
                                    message = message,
                                    thinkingExpanded = thinkingExpansion[message.id] == true,
                                    onThinkingExpandedChange = { expanded ->
                                        thinkingExpansion[message.id] = expanded
                                    }
                                )
                            }
                        }
                    }

                    GuideComposer(
                        value = input,
                        onValueChange = { input = it },
                        onSend = ::send,
                        onModel = { showModel = true },
                        onMore = {
                            dialogTitle = "更多功能"
                            dialogBody = "附件、图片输入和更多工具入口将在后续版本开放。"
                        },
                        onVoice = {
                            dialogTitle = "语音输入"
                            dialogBody = "语音输入尚未开放，当前可以使用文字与指南对话。"
                        },
                        onStop = {
                            stopGenerationRequested.set(true)
                            engineState.value?.requestStopGeneration()
                        },
                        generating = generating
                    )
                } else {
                    GuideSettingsScreen(
                        modifier = Modifier.weight(1f),
                        modelLabel = "本地 Qwen 模型",
                        accessibilityEnabled = accessibilitySystemEnabled,
                        accessibilityConnected = accessibilityConnected,
                        accessibilityStatusDetail = accessibilityCapabilityStatus,
                        notificationGranted = notificationGranted,
                        onModel = { showModel = true },
                        onPermissions = { showPermissionSetup = true },
                        onAccessibilitySettings = onOpenAccessibilitySettings,
                        onDiagnostics = onExportDiagnostics
                    )
                }

                if (!keyboardVisible) {
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .height(76.dp)
                            .background(
                                Brush.verticalGradient(
                                    listOf(Color(0x00FFFFFF), Color(0xFFF7F8FA))
                                )
                            )
                            .layerBackdrop(backdrop)
                    )
                }
            }

            if (!keyboardVisible) {
                GuideBottomNavigation(
                    backdrop = backdrop,
                    selectedTab = selectedTab,
                    onSelectTab = { selectedTab = it },
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 8.dp)
                )
            }
        }
    }

    if (drawerOffset > 0.dp) {
        Box(
            Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.30f))
                .graphicsLayer { alpha = (drawerOffset.value / sidebarWidth.value).coerceIn(0f, 1f) }
                .clickable { showSidebar = false }
        )
    }

    Box(
        Modifier
            .width(sidebarWidth)
            .fillMaxSize()
            .graphicsLayer { translationX = (drawerOffset - sidebarWidth).toPx() }
    ) {
        GuideConversationSidebar(
            sessions = sessions,
            selectedSessionId = activeSessionId,
            searchOpen = sidebarSearchOpen,
            searchQuery = sidebarSearchQuery,
            onSearchQueryChange = { sidebarSearchQuery = it },
            onSelectSession = ::selectChatSession,
            onNewChat = {
                sidebarSearchOpen = false
                sidebarSearchQuery = ""
                beginNewChat()
            },
            onToggleSearch = {
                sidebarSearchOpen = !sidebarSearchOpen
                if (!sidebarSearchOpen) sidebarSearchQuery = ""
            },
            onOpenSettings = {
                selectedTab = 1
                showSidebar = false
            }
        )
    }


    if (showModel) {
        ModelManagerDialog(
            onDismiss = { showModel = false },
            onModelDeleting = {
                engineState.value?.close()
                engineState.value = null
            },
            onOpenPermissions = { showPermissionSetup = true }
        )
    }

    if (dialogTitle != null) {
        GuideInfoDialog(
            title = dialogTitle.orEmpty(),
            body = dialogBody,
            onDismiss = { dialogTitle = null }
        )
    }
}
