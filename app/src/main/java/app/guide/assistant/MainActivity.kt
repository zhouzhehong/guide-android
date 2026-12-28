package app.guide.assistant

import app.guide.assistant.accessibility.GuideAccessibilityService
import app.guide.assistant.accessibility.GuideAccessibilityBridgeClient
import app.guide.assistant.accessibility.AccessibilityKeepAliveService
import app.guide.assistant.accessibility.GuideAccessibilityLifecycleLog
import app.guide.assistant.system.GuideActionDispatcher
import app.guide.assistant.ui.AccessibilitySetupScreen
import app.guide.assistant.ui.NotificationPermissionSetupScreen
import app.guide.assistant.security.DeviceGateScreen
import app.guide.assistant.security.DevicePreflight
import app.guide.assistant.security.PreflightLoadingScreen
import app.guide.assistant.model.ModelManagerDialog
import app.guide.assistant.model.ModelScopeModelInstaller
import app.guide.assistant.model.MnnLocalEngine

import android.os.Bundle
import android.content.Intent
import android.provider.Settings
import android.Manifest
import android.app.NotificationManager
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.platform.LocalContext
import androidx.compose.runtime.DisposableEffect
import java.io.File
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

private val Canvas = Color(0xFFFAF9F6)
private val Ink = Color(0xFF242522)
private val Muted = Color(0xFF777873)
private val Hairline = Color(0xFFEAE8E2)
private val Accent = Color(0xFFE9783D)
private val UserSurface = Color(0xFFF0EFEA)

class MainActivity : ComponentActivity() {
    private lateinit var accessibilityBridgeClient: GuideAccessibilityBridgeClient

    // Keep the current Android setting separate from the one-time onboarding state.
    // Some OEM builds can temporarily fail to report an already-granted service after
    // the app process is recreated; that must not replay first-run authorization onboarding.
    private val accessibilitySetupComplete = mutableStateOf<Boolean?>(null)
    private val accessibilitySystemEnabled = mutableStateOf(false)
    private val notificationGranted = mutableStateOf(false)
    private val liveUpdateGranted = mutableStateOf(false)

    private fun refreshPermissionStates() {
        val systemAccessibilityEnabled = GuideAccessibilityService.isEnabled(this)
        val onboardingPrefs = getSharedPreferences("guide_permission_setup", MODE_PRIVATE)
        if (systemAccessibilityEnabled) {
            onboardingPrefs.edit().putBoolean("accessibility_authorized_once", true).apply()
        }
        accessibilitySystemEnabled.value = systemAccessibilityEnabled
        accessibilitySetupComplete.value = accessibilitySystemEnabled.value ||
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
        AccessibilityKeepAliveService.sync(this, accessibilitySystemEnabled.value)
        if (accessibilitySystemEnabled.value) {
            accessibilityBridgeClient.bind()
        } else {
            accessibilityBridgeClient.close()
        }
    }

    override fun onDestroy() {
        if (::accessibilityBridgeClient.isInitialized) accessibilityBridgeClient.close()
        super.onDestroy()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        accessibilityBridgeClient = GuideAccessibilityBridgeClient(this)
        GuideAccessibilityLifecycleLog.record(
            this,
            "main:onCreate pid=" + android.os.Process.myPid() + " pss_kb=" + android.os.Debug.getPss()
        )
        refreshPermissionStates()
        if (accessibilitySystemEnabled.value) accessibilityBridgeClient.bind()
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


private fun onOpenNotificationSettings(context: android.content.Context) {
    val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
        putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
    }
    runCatching { context.startActivity(intent) }
}

private fun isLiveUpdateSettingsAvailable(context: android.content.Context): Boolean {
    if (Build.VERSION.SDK_INT < 36) return false
    val intent = Intent(Settings.ACTION_APP_NOTIFICATION_PROMOTION_SETTINGS).apply {
        putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
    }
    return intent.resolveActivity(context.packageManager) != null
}

private fun onOpenLiveUpdateSettings(context: android.content.Context) {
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


private data class ChatMessage(val id: Long, val fromUser: Boolean, val text: String)

@Composable
private fun GuideTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = lightColorScheme(
            primary = Accent,
            onPrimary = Color.White,
            background = Canvas,
            surface = Color.White,
            onBackground = Ink,
            onSurface = Ink
        ),
        content = content
    )
}

@Composable
private fun GuideRoot(
    accessibilitySetupComplete: Boolean,
    accessibilitySystemEnabled: Boolean,
    accessibilityBridgeClient: GuideAccessibilityBridgeClient,
    notificationGranted: Boolean,
    liveUpdateGranted: Boolean,
    onRefreshPermissionStates: () -> Unit,
    onOpenAccessibilitySettings: () -> Unit,
    onExportDiagnostics: () -> Unit
) {
    val activityContext = LocalContext.current
    val appContext = activityContext.applicationContext
    var text by rememberSaveable { mutableStateOf("") }
    var showModel by remember { mutableStateOf(false) }
    var showPermissionSetup by rememberSaveable { mutableStateOf(false) }
    val onboardingPrefs = remember {
        activityContext.getSharedPreferences("guide_permission_setup", android.content.Context.MODE_PRIVATE)
    }
    var permissionSetupDismissed by rememberSaveable {
        mutableStateOf(onboardingPrefs.getBoolean("permission_setup_dismissed", false))
    }
    var notificationPromptAttempted by rememberSaveable {
        mutableStateOf(onboardingPrefs.getBoolean("notification_prompt_attempted", false))
    }
    var liveUpdateSettingsAttempted by rememberSaveable {
        mutableStateOf(onboardingPrefs.getBoolean("live_update_settings_attempted", false))
    }
    var accessibilityConnected by remember { mutableStateOf(false) }
    var accessibilityCheckRequest by remember { mutableIntStateOf(0) }
    var nextId by remember { mutableLongStateOf(1L) }
    val messages = remember { mutableStateListOf<ChatMessage>() }
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val modelInstaller = remember { ModelScopeModelInstaller(appContext) }
    val actionDispatcher = remember(activityContext, accessibilityBridgeClient) {
        GuideActionDispatcher(activityContext, accessibilityBridgeClient)
    }
    val engineState = remember { mutableStateOf<MnnLocalEngine?>(null) }
    var generating by remember { mutableStateOf(false) }
    val thinkingLabel = stringResource(R.string.thinking_label)
    val missingModelReply = stringResource(R.string.model_required_reply)
    val generationErrorPrefix = stringResource(R.string.generation_error_prefix)

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {
        onRefreshPermissionStates()
    }

    LaunchedEffect(accessibilitySetupComplete, accessibilitySystemEnabled, accessibilityCheckRequest) {
        if (!accessibilitySetupComplete || !accessibilitySystemEnabled) {
            accessibilityConnected = false
            return@LaunchedEffect
        }
        while (true) {
            accessibilityConnected = accessibilityBridgeClient.isServiceConnected()
            delay(2_000L)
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
                kotlinx.coroutines.delay(350L)
                if (
                    activityContext.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                ) {
                    notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                } else {
                    onOpenNotificationSettings(activityContext)
                }
            } else if (
                notificationGranted &&
                !liveUpdateGranted &&
                Build.VERSION.SDK_INT >= 36 &&
                !liveUpdateSettingsAttempted &&
                isLiveUpdateSettingsAvailable(activityContext)
            ) {
                liveUpdateSettingsAttempted = true
                onboardingPrefs.edit().putBoolean("live_update_settings_attempted", true).apply()
                kotlinx.coroutines.delay(350L)
                onOpenLiveUpdateSettings(activityContext)
            }
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            engineState.value?.close()
            engineState.value = null
        }
    }

    fun send() {
        val value = text.trim()
        if (value.isEmpty() || generating) return

        text = ""
        messages.add(ChatMessage(nextId++, true, value))
        val assistantMessageId = nextId++
        messages.add(ChatMessage(assistantMessageId, false, thinkingLabel))
        generating = true

        scope.launch {
            try {
                if (!modelInstaller.isInstalled()) {
                    val index = messages.indexOfFirst { it.id == assistantMessageId }
                    if (index >= 0) messages[index] = ChatMessage(assistantMessageId, false, missingModelReply)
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
                    val rawAnswer = activeEngine.generate(value).text
                    val answer = actionDispatcher.dispatch(rawAnswer, activeEngine) ?: rawAnswer
                    val index = messages.indexOfFirst { it.id == assistantMessageId }
                    if (index >= 0) {
                        messages[index] = ChatMessage(
                            assistantMessageId,
                            false,
                            answer.ifBlank { generationErrorPrefix + "Empty model response." }
                        )
                    }
                }
            } catch (error: Exception) {
                val detail = error.message?.take(180)?.let { ": $it" }.orEmpty()
                val index = messages.indexOfFirst { it.id == assistantMessageId }
                if (index >= 0) {
                    messages[index] = ChatMessage(assistantMessageId, false, generationErrorPrefix + detail)
                }
                engineState.value?.close()
                engineState.value = null
            } finally {
                generating = false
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
                if (Build.VERSION.SDK_INT >= 33 &&
                    activityContext.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                ) {
                    notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                } else {
                    onOpenNotificationSettings(activityContext)
                }
            },
            onOpenNotificationSettings = {
                onOpenNotificationSettings(activityContext)
            },
            onOpenLiveUpdateSettings = {
                onOpenLiveUpdateSettings(activityContext)
            },
            onOpenAccessibilitySettings = onOpenAccessibilitySettings,
            onContinue = {
                permissionSetupDismissed = true
                showPermissionSetup = false
                onboardingPrefs.edit().putBoolean("permission_setup_dismissed", true).apply()
            }
        )
        return
    }

    Surface(Modifier.fillMaxSize(), color = Canvas) {
        Column(
            Modifier
                .fillMaxSize()
                .imePadding()
                .windowInsetsPadding(WindowInsets.navigationBars)
        ) {
            TopBar(
                onModel = { showModel = true },
                onAccess = { showPermissionSetup = true },
                onDiagnostics = onExportDiagnostics
            )

            if (!accessibilityConnected) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 22.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        if (accessibilitySystemEnabled) {
                            "Android 当前仍报告无障碍授权已开启，但服务实例暂未连接。重新打开应用不会修复系统绑定；请先检查系统状态。"
                        } else {
                            "Guide 记录到你此前已完成无障碍授权，但 Android 当前未确认授权处于开启状态。为避免重复首次引导，应用不会自动再次弹出授权页；请手动检查系统状态。"
                        },
                        color = Muted,
                        fontSize = 11.sp,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = {
                        onRefreshPermissionStates()
                        accessibilityCheckRequest += 1
                    }) {
                        Text("重新检查", color = Muted, fontSize = 11.sp)
                    }
                    TextButton(onClick = onOpenAccessibilitySettings) {
                        Text("查看系统状态", color = Muted, fontSize = 11.sp)
                    }
                }
            }

            if (messages.isEmpty()) {
                EmptyState(
                    modifier = Modifier.weight(1f),
                    onSuggestion = { text = it }
                )
            } else {
                LazyColumn(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    state = listState,
                    contentPadding = PaddingValues(horizontal = 22.dp, vertical = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(22.dp)
                ) {
                    items(messages, key = { it.id }) { MessageItem(it) }
                }
            }

            Composer(
                value = text,
                onValueChange = { text = it },
                onSend = ::send,
                onModel = { showModel = true }
            )
        }
    }

    if (showModel) {
        ModelManagerDialog(
            onDismiss = { showModel = false },
            onModelDeleting = {
                engineState.value?.close()
                engineState.value = null
            }
        )
    }

}

@Composable
private fun TopBar(onModel: () -> Unit, onAccess: () -> Unit, onDiagnostics: () -> Unit) {
    Column {
        Row(
            Modifier.fillMaxWidth().height(66.dp).padding(horizontal = 22.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            BrandMark()
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.Center) {
                Text(stringResource(R.string.app_name), color = Ink, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                Text(stringResource(R.string.topbar_subtitle), color = Muted, fontSize = 11.sp)
            }
            TextButton(onClick = onModel) { Text(stringResource(R.string.model_button), color = Muted, fontSize = 12.sp) }
            TextButton(onClick = onAccess) { Text(stringResource(R.string.access_button), color = Muted, fontSize = 12.sp) }
            TextButton(onClick = onDiagnostics) { Text("诊断", color = Muted, fontSize = 12.sp) }
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(Hairline))
    }
}

@Composable
private fun BrandMark() {
    Box(
        Modifier.size(38.dp).clip(RoundedCornerShape(12.dp)).background(Color(0xFFFFE9DC)),
        contentAlignment = Alignment.Center
    ) {
        Text("G", color = Accent, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun EmptyState(modifier: Modifier, onSuggestion: (String) -> Unit) {
    Column(
        modifier.fillMaxWidth().padding(horizontal = 25.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.Start
    ) {
        Box(
            Modifier.size(36.dp).clip(CircleShape).background(Color(0xFFFFE9DC)),
            contentAlignment = Alignment.Center
        ) { Text("✳", color = Accent, fontSize = 18.sp) }
        Spacer(Modifier.height(23.dp))
        Text(
            stringResource(R.string.empty_title),
            color = Ink,
            fontSize = 31.sp,
            lineHeight = 39.sp,
            fontWeight = FontWeight.Medium,
            letterSpacing = (-0.9).sp
        )
        Spacer(Modifier.height(10.dp))
        Text(
            stringResource(R.string.empty_subtitle),
            color = Muted,
            fontSize = 15.sp,
            lineHeight = 23.sp
        )
        Spacer(Modifier.height(29.dp))
        Text(stringResource(R.string.suggestions_label), color = Muted, fontSize = 10.sp, letterSpacing = 1.1.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(10.dp))
        Suggestion(stringResource(R.string.suggestion_one), onSuggestion)
        Suggestion(stringResource(R.string.suggestion_two), onSuggestion)
        Suggestion(stringResource(R.string.suggestion_three), onSuggestion)
    }
}

@Composable
private fun Suggestion(label: String, onClick: (String) -> Unit) {
    Surface(
        onClick = { onClick(label) },
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
        shape = RoundedCornerShape(14.dp),
        color = Color.White.copy(alpha = 0.55f),
        border = BorderStroke(1.dp, Hairline)
    ) {
        Row(
            Modifier.padding(horizontal = 15.dp, vertical = 13.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(label, color = Color(0xFF41423E), fontSize = 13.sp, modifier = Modifier.weight(1f))
            Text("↗", color = Muted, fontSize = 15.sp)
        }
    }
}

@Composable
private fun Composer(value: String, onValueChange: (String) -> Unit, onSend: () -> Unit, onModel: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp)) {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(23.dp),
            color = Color.White,
            border = BorderStroke(1.dp, Color(0xFFE4E2DC)),
            shadowElevation = 1.dp
        ) {
            Column(Modifier.padding(start = 17.dp, end = 10.dp, top = 13.dp, bottom = 8.dp)) {
                BasicTextField(
                    value = value,
                    onValueChange = onValueChange,
                    modifier = Modifier.fillMaxWidth().padding(top = 2.dp, bottom = 11.dp),
                    minLines = 1,
                    maxLines = 5,
                    textStyle = MaterialTheme.typography.bodyLarge.copy(color = Ink, fontSize = 15.sp, lineHeight = 22.sp),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = { onSend() }),
                    decorationBox = { inner ->
                        Box {
                            if (value.isEmpty()) Text(stringResource(R.string.input_hint), color = Color(0xFF9A9A94), fontSize = 15.sp)
                            inner()
                        }
                    }
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = onModel) {
                        Text(stringResource(R.string.model_status), color = Muted, fontSize = 11.sp)
                    }
                    Spacer(Modifier.weight(1f))
                    Surface(
                        onClick = onSend,
                        modifier = Modifier.size(36.dp),
                        shape = CircleShape,
                        color = if (value.isNotBlank()) Ink else Color(0xFFE7E6E1)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Text("↑", color = if (value.isNotBlank()) Color.White else Muted, fontSize = 21.sp)
                        }
                    }
                }
            }
        }
        Text(
            stringResource(R.string.disclaimer),
            Modifier.fillMaxWidth().padding(top = 8.dp),
            color = Color(0xFF9A9A94),
            fontSize = 10.sp
        )
    }
}

@Composable
private fun MessageItem(message: ChatMessage) {
    if (message.fromUser) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            Surface(
                modifier = Modifier.fillMaxWidth(0.88f),
                shape = RoundedCornerShape(19.dp),
                color = UserSurface
            ) {
                Text(message.text, Modifier.padding(horizontal = 16.dp, vertical = 13.dp), color = Ink, fontSize = 15.sp, lineHeight = 23.sp)
            }
        }
    } else {
        Column(Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.app_name), color = Accent, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(7.dp))
            Text(message.text, color = Ink, fontSize = 15.sp, lineHeight = 24.sp)
        }
    }
}

@Composable
private fun InfoDialog(title: String, body: String, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title, color = Ink, fontWeight = FontWeight.SemiBold) },
        text = { Text(body, color = Muted, lineHeight = 22.sp) },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.close_label), color = Accent) }
        },
        containerColor = Color.White,
        shape = RoundedCornerShape(22.dp)
    )
}
