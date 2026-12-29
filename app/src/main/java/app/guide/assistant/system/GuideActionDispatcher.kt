package app.guide.assistant.system

import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.SystemClock
import android.provider.AlarmClock
import android.provider.Settings
import app.guide.assistant.accessibility.AccessibilityWindowSnapshot
import app.guide.assistant.accessibility.GuideAccessibilityService
import app.guide.assistant.accessibility.GuideAccessibilityBridgeClient
import app.guide.assistant.accessibility.GuideAccessibilityLifecycleLog
import app.guide.assistant.model.MnnLocalEngine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicLong

/** Executes only the small, validated set of Android actions requested by the model. */
class GuideActionDispatcher(
    context: Context,
    private val accessibilityBridgeClient: GuideAccessibilityBridgeClient
) {
    private val appContext = context.applicationContext
    private val launchContext = context
    private val packageManager = appContext.packageManager
    private val nextEventId = AtomicLong(1L)
    @Volatile private var nextExpectedForegroundPackage: String? = null

    private companion object {
        const val MAX_ACTIONS_PER_TURN = 8
        // Keys are normalized with normalizeAppKey(): lowercase and no spaces/punctuation.
        val APP_PACKAGE_ALIASES = mapOf(
            "微信" to "com.tencent.mm",
            "wechat" to "com.tencent.mm",
            "weixin" to "com.tencent.mm",
            "高德" to "com.autonavi.minimap",
            "高德地图" to "com.autonavi.minimap",
            "amap" to "com.autonavi.minimap",
            "支付宝" to "com.eg.android.AlipayGphone",
            "alipay" to "com.eg.android.AlipayGphone",
            "qq" to "com.tencent.mobileqq",
            "腾讯qq" to "com.tencent.mobileqq",
            "百度地图" to "com.baidu.BaiduMap",
            "baidu map" to "com.baidu.BaiduMap",
            "baidumap" to "com.baidu.BaiduMap",
            "chrome" to "com.android.chrome",
            "googlechrome" to "com.android.chrome",
            "谷歌浏览器" to "com.android.chrome",
            "edge" to "com.microsoft.emmx",
            "microsoftedge" to "com.microsoft.emmx",
            "edge浏览器" to "com.microsoft.emmx"
        )
        const val MAX_ACTION_JSON_CHARS = 64 * 1024
        const val MAX_RESULT_SUMMARY_CHARS = 180
        val FAILURE_MARKERS = arrayOf(
            "失败", "无法", "未能", "没有找到", "无效", "已停止", "尚未连接",
            "尚未开启", "已关闭", "请重新启用", "不会自动提交", "未执行",
            "not found", "failed", "unable"
        )
        val CONSEQUENTIAL_TERMS = arrayOf(
            "发送", "发消息", "发布", "付款", "支付", "转账", "购买", "下单",
            "删除", "清空", "注销", "改密码", "修改密码", "send message", "post",
            "pay", "payment", "transfer", "purchase", "delete", "remove account",
            "change password"
        )
        val SENSITIVE_FIELD_PATTERN = Regex("""(?i)(token|password|secret|key)=\S+""")
    }

    suspend fun dispatch(
        modelOutput: String,
        engine: MnnLocalEngine,
        onToolEvent: (ToolExecutionEvent) -> Unit = {},
        onProcessSummary: (String) -> Unit = {}
    ): String? {
        nextExpectedForegroundPackage = null
        val envelope = parseEnvelope(modelOutput)
        if (envelope == null) {
            if (looksLikeActionRequest(modelOutput)) {
                onProcessSummary("模型尝试生成手机操作指令，但返回格式无法解析；为避免误操作，本轮没有执行。")
                return "我识别到这是一个手机操作请求，但模型返回的指令格式不正确，因此没有执行。请再试一次。"
            }
            return null
        }
        envelope.reasoningSummary.takeIf { it.isNotBlank() }?.let(onProcessSummary)
        val actionCount = minOf(envelope.actions.size, MAX_ACTIONS_PER_TURN)
        val results = ArrayList<String>(actionCount)

        for (index in 0 until actionCount) {
            val action = envelope.actions[index]
            val result = when (normalizedActionType(action)) {
                "launch_app" -> track(
                    "打开应用",
                    "通过 Android 启动指定应用",
                    onToolEvent
                ) { launchApp(actionAppIdentifier(action)) }

                "set_alarm" -> track(
                    "设置闹钟",
                    "调用 Android 闹钟设置界面",
                    onToolEvent
                ) { setAlarm(action) }

                "set_timer" -> track(
                    "启动计时器",
                    "调用 Android 系统计时器",
                    onToolEvent
                ) { setTimer(action) }

                "open_settings" -> track(
                    "打开系统设置",
                    "跳转到请求的 Android 设置页面",
                    onToolEvent
                ) { openSettings(action.optString("setting")) }

                "inspect_and_interact" -> track(
                    "手机界面操作",
                    "读取当前应用界面，并执行受限的用户指定操作",
                    onToolEvent
                ) { inspectAndInteract(action.optString("task"), engine) }

                // Ignore unknown model output instead of exposing parser errors to users.
                else -> ""
            }
            if (result.isNotBlank()) results += result
        }
        if (envelope.actions.size > MAX_ACTIONS_PER_TURN) {
            results += "为控制执行范围，本轮最多执行 $MAX_ACTIONS_PER_TURN 项操作。"
        }

        if (results.isEmpty() && envelope.actions.isNotEmpty()) {
            onProcessSummary("模型返回了无法识别的动作类型；为避免误操作，本轮没有执行。")
            return "模型返回的操作指令无法识别，本轮没有执行任何操作。请重试。"
        }
        return buildString {
            if (envelope.message.isNotBlank()) append(envelope.message.trim())
            results.forEach { result ->
                if (isNotEmpty()) append('\n')
                append(result)
            }
        }.ifBlank { "操作请求已处理。" }
    }

    private suspend fun track(
        toolName: String,
        purpose: String,
        onToolEvent: (ToolExecutionEvent) -> Unit,
        action: suspend () -> String
    ): String {
        val id = nextEventId.getAndIncrement()
        val startedAt = SystemClock.elapsedRealtime()
        onToolEvent(
            ToolExecutionEvent(
                id = id,
                toolName = toolName,
                purpose = purpose,
                status = ToolEventStatus.RUNNING
            )
        )

        return try {
            val result = action()
            val elapsed = (SystemClock.elapsedRealtime() - startedAt).coerceAtLeast(0L)
            val failed = isFailureResult(result)
            onToolEvent(
                ToolExecutionEvent(
                    id = id,
                    toolName = toolName,
                    purpose = purpose,
                    status = if (failed) ToolEventStatus.FAILED else ToolEventStatus.COMPLETED,
                    resultSummary = result.take(MAX_RESULT_SUMMARY_CHARS),
                    durationMs = elapsed
                )
            )
            result
        } catch (cancelled: CancellationException) {
            val elapsed = (SystemClock.elapsedRealtime() - startedAt).coerceAtLeast(0L)
            onToolEvent(
                ToolExecutionEvent(
                    id = id,
                    toolName = toolName,
                    purpose = purpose,
                    status = ToolEventStatus.FAILED,
                    resultSummary = "操作已取消。",
                    durationMs = elapsed
                )
            )
            throw cancelled
        } catch (error: Exception) {
            val elapsed = (SystemClock.elapsedRealtime() - startedAt).coerceAtLeast(0L)
            val safeError = error.message
                ?.replace(SENSITIVE_FIELD_PATTERN, "$1=[已隐藏]")
                ?.take(120)
                .orEmpty()
            onToolEvent(
                ToolExecutionEvent(
                    id = id,
                    toolName = toolName,
                    purpose = purpose,
                    status = ToolEventStatus.FAILED,
                    resultSummary = safeError.ifBlank { "执行失败：" + error.javaClass.simpleName },
                    durationMs = elapsed
                )
            )
            "操作失败：" + error.javaClass.simpleName + "。"
        }
    }

    private fun isFailureResult(result: String): Boolean {
        val value = result.lowercase()
        return FAILURE_MARKERS.any(value::contains)
    }

    private data class LauncherTarget(val label: String, val packageName: String, val activityName: String)

    /**
     * Supplies a bounded inventory of installed packages for app-opening requests.
     * QUERY_ALL_PACKAGES makes this inventory broader than launcher-only visibility.
     * Only entries marked launchable should be selected for launch_app actions.
     */
    fun promptWithLauncherInventory(userText: String): String {
        // Query real desktop-launchable apps before every model turn so the model
        // never has to guess which apps actually exist on this device.

        // Use only real launcher activities: do not inject hidden/system packages
        // that have no desktop entry into the model's app-selection context.
        val targets = findLauncherTargets()
            .filter { it.label.isNotBlank() }
            .distinctBy { it.packageName }
        if (targets.isEmpty()) {
            return buildString {
                appendLine("用户原始请求：")
                appendLine(userText)
                appendLine()
                append("当前设备没有查询到 MAIN + LAUNCHER 桌面应用入口。不要猜测包名或应用；请提示用户检查 Guide 的应用列表可见性和系统后台弹出界面设置。")
            }
        }

        val inventory = targets.joinToString("\n") { target ->
            "${target.label} | ${target.packageName}"
        }
        val smallInventoryHint = if (targets.size < 5) {
            "注意：系统只返回了 ${targets.size} 个桌面应用入口，数量异常偏少。若目标应用不在清单中，请提示用户检查系统设置中的“获取应用列表/应用可见性”和“后台弹出界面”相关开关（不同国产 ROM 的名称可能不同）。"
        } else {
            ""
        }
        return buildString {
            appendLine("用户原始请求：")
            appendLine(userText)
            appendLine()
            appendLine("当前设备真实可启动桌面应用清单（显示名称 | 包名）：")
            appendLine(inventory)
            appendLine()
            if (smallInventoryHint.isNotBlank()) {
                appendLine(smallInventoryHint)
            }
            append("应用选择规则：只能从清单中选择；优先使用精确显示名称或包名；不得猜测清单外的应用。")
        }
    }

    private fun findLauncherTargets(): List<LauncherTarget> {
        val query = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return packageManager.queryIntentActivities(query, PackageManager.ResolveInfoFlags.of(0L))
            .mapNotNull { info ->
                val activity = info.activityInfo ?: return@mapNotNull null
                LauncherTarget(
                    info.loadLabel(packageManager)?.toString().orEmpty(),
                    activity.packageName,
                    activity.name
                )
            }
            .distinctBy { it.packageName }
    }

    private fun normalizeAppKey(value: String): String =
        value.lowercase().replace(Regex("[\\s\\p{Punct}，。！？、（）【】《》·_-]+"), "")

    private fun actionAppIdentifier(action: JSONObject): String {
        val keys = listOf("app", "app_name", "package_name", "package", "pkg", "name", "target")
        return keys.firstNotNullOfOrNull { key ->
            action.optString(key).takeIf { it.isNotBlank() && it != "null" }
        }?.trim().orEmpty()
    }

    private fun normalizedActionType(action: JSONObject): String {
        val type = action.optString("type").trim().lowercase()
        return when (type) {
            "open_app", "start_app", "start_application", "launch", "open" ->
                if (actionAppIdentifier(action).isNotBlank()) "launch_app" else type
            else -> type
        }
    }

    private fun launcherInventoryWarning(count: Int): String =
        if (count < 5) {
            "系统目前只查询到 $count 个桌面应用入口，数量偏少。若应用列表不完整，请在系统设置中检查 Guide 的“获取应用列表/应用可见性”和“后台弹出界面”相关权限开关（不同 ColorOS 版本名称可能不同）。"
        } else {
            ""
        }

    private fun launchApp(appName: String): String {
        if (appName.isBlank()) return "没有识别到要打开的应用名称。"

        val targets = findLauncherTargets()
            .filter { it.label.isNotBlank() }
            .distinctBy { it.packageName }
        val inventoryWarning = launcherInventoryWarning(targets.size)
        val requestedKey = normalizeAppKey(appName)

        // Priority 1: exact package-name match, then exact known alias -> package.
        val packageMatches = targets.filter {
            it.packageName.equals(appName.trim(), ignoreCase = true)
        }
        val aliasPackage = APP_PACKAGE_ALIASES[requestedKey]
        val aliasMatches = if (packageMatches.isEmpty() && aliasPackage != null) {
            targets.filter { it.packageName.equals(aliasPackage, ignoreCase = true) }
        } else {
            emptyList()
        }

        // Priority 2: exact launcher label (case-insensitive, normalized fallback).
        val exactLabelMatches = if (packageMatches.isEmpty() && aliasMatches.isEmpty()) {
            targets.filter {
                it.label.equals(appName.trim(), ignoreCase = true) ||
                    normalizeAppKey(it.label) == requestedKey
            }
        } else {
            emptyList()
        }

        // Priority 3: case-insensitive contains matching, with explicit disambiguation.
        val fuzzyMatches = if (
            packageMatches.isEmpty() &&
            aliasMatches.isEmpty() &&
            exactLabelMatches.isEmpty()
        ) {
            targets.filter { target ->
                val label = target.label
                label.contains(appName.trim(), ignoreCase = true) ||
                    appName.trim().contains(label, ignoreCase = true) ||
                    normalizeAppKey(label).contains(requestedKey) ||
                    requestedKey.contains(normalizeAppKey(label))
            }
        } else {
            emptyList()
        }

        val matches = when {
            packageMatches.isNotEmpty() -> packageMatches
            aliasMatches.isNotEmpty() -> aliasMatches
            exactLabelMatches.isNotEmpty() -> exactLabelMatches
            else -> fuzzyMatches
        }

        if (matches.isEmpty()) {
            return buildString {
                append("没有找到名为“")
                append(appName)
                append("”的可启动桌面应用。")
                if (inventoryWarning.isNotBlank()) append("\n").append(inventoryWarning)
            }
        }
        if (matches.size > 1) {
            return buildString {
                append("“")
                append(appName)
                append("”匹配到多个应用，请选择：")
                append(matches.take(8).joinToString("；") { "${it.label}（${it.packageName}）" })
                append("。")
                if (inventoryWarning.isNotBlank()) append("\n").append(inventoryWarning)
            }
        }

        val target = matches.single()
        return try {
            // Match the Android launcher task behavior. NEW_TASK ensures that a
            // third-party app is launched into its own task instead of being
            // nested inside Guide's task. RESET_TASK_IF_NEEDED lets Android bring
            // an existing target task forward in its normal launcher state.
            val intent = Intent(Intent.ACTION_MAIN)
                .addCategory(Intent.CATEGORY_LAUNCHER)
                .setComponent(ComponentName(target.packageName, target.activityName))
                .addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED
                )

            if (launchContext is Activity &&
                !launchContext.isFinishing &&
                !launchContext.isDestroyed
            ) {
                // Keep the visible Activity context so Android can honor the
                // foreground launch, while NEW_TASK separates the app task.
                launchContext.startActivity(intent)
            } else {
                // Non-Activity contexts also use the same launcher task flags.
                appContext.startActivity(intent)
            }

            nextExpectedForegroundPackage = target.packageName
            buildString {
                append("已请求 Android 启动：")
                append(target.label)
                append("。")
                if (inventoryWarning.isNotBlank()) append("\n").append(inventoryWarning)
            }
        } catch (error: Exception) {
            val reasonCode = when (error) {
                is SecurityException -> "APP_START_SECURITY_BLOCKED"
                is android.content.ActivityNotFoundException -> "APP_START_TARGET_NOT_FOUND"
                else -> "APP_START_FAILED_${error.javaClass.simpleName}"
            }
            "启动“${target.label}”失败（${reasonCode}）。请确认应用仍已安装并允许系统启动。"
        }
    }

    private fun setAlarm(action: JSONObject): String {
        val hour = action.optInt("hour", -1)
        val minute = action.optInt("minute", -1)
        if (hour !in 0..23 || minute !in 0..59) return "闹钟时间无效，请重新确认小时和分钟。"
        val intent = Intent(AlarmClock.ACTION_SET_ALARM)
            .putExtra(AlarmClock.EXTRA_HOUR, hour)
            .putExtra(AlarmClock.EXTRA_MINUTES, minute)
            .putExtra(AlarmClock.EXTRA_MESSAGE, action.optString("message", ""))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return startSystemIntent(intent, "闹钟设置界面")
    }

    private fun setTimer(action: JSONObject): String {
        val seconds = action.optInt("seconds", -1)
        if (seconds !in 1..86_400) return "计时器时长无效，请重新确认。"
        val intent = Intent(AlarmClock.ACTION_SET_TIMER)
            .putExtra(AlarmClock.EXTRA_LENGTH, seconds)
            .putExtra(AlarmClock.EXTRA_MESSAGE, action.optString("message", ""))
            .putExtra(AlarmClock.EXTRA_SKIP_UI, false)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return startSystemIntent(intent, "系统计时器")
    }

    private fun openSettings(setting: String): String {
        val action = when (setting.lowercase()) {
            "wifi" -> Settings.ACTION_WIFI_SETTINGS
            "bluetooth" -> Settings.ACTION_BLUETOOTH_SETTINGS
            "display" -> Settings.ACTION_DISPLAY_SETTINGS
            "sound" -> Settings.ACTION_SOUND_SETTINGS
            "date_time" -> Settings.ACTION_DATE_SETTINGS
            "accessibility" -> Settings.ACTION_ACCESSIBILITY_SETTINGS
            else -> return "不支持打开这个系统设置页面。"
        }
        return startSystemIntent(Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), "系统设置")
    }

    private fun startSystemIntent(intent: Intent, description: String): String = try {
        appContext.startActivity(intent)
        "已调用 Android 系统接口打开" + description + "；最终设置由系统界面完成。"
    } catch (error: Exception) {
        "无法打开" + description + "：" + error.javaClass.simpleName + "。"
    }

    private suspend fun inspectAndInteract(task: String, engine: MnnLocalEngine): String {
        if (task.isBlank()) return "没有提供应用内操作目标。"

        val expectedPackage = nextExpectedForegroundPackage
        if (!expectedPackage.isNullOrBlank()) {
            nextExpectedForegroundPackage = null
            val foregroundReady = accessibilityBridgeClient.awaitForegroundPackage(
                expectedPackage,
                timeoutMs = 6_000L
            )
            if (!foregroundReady) {
                return "已请求打开目标应用，但 Android 尚未确认它已切换到前台。为避免在错误页面操作，本轮已停止；请确认目标应用已显示后重试。"
            }
        }

        // Accessibility binding is system-managed. Query its current state immediately;
        // do not sleep or poll on an app-defined retry schedule.
        val serviceConnected = accessibilityBridgeClient.isServiceConnected()
        if (!serviceConnected) {
            return if (GuideAccessibilityService.isEnabled(appContext)) {
                "Android 系统仍记录着无障碍授权，但独立服务进程尚未连接。无需重复开启授权；请检查系统无障碍服务状态后重试。"
            } else {
                "无障碍服务当前已在系统设置中关闭。请重新启用指南手机操作服务后再试。"
            }
        }

        var snapshot = accessibilityBridgeClient.readActiveWindowSnapshot()
            ?.let(AccessibilityWindowSnapshot::fromModelJson)
        if (isConsequentialTask(task)) {
            return "这项请求涉及发送、付款、购买、删除或账号安全操作。指南不会自动提交这类操作，请你在目标应用中亲自确认。"
        }

        var visualFallback = snapshot?.let {
            it.nodes.isEmpty() || it.readableTextCount == 0
        } ?: true
        var visualDescription: String? = null
        if (visualFallback) {
            visualDescription = accessibilityBridgeClient.withEphemeralScreenshot { png ->
                engine.understandScreenshot(task, png)
            }
            if (visualDescription.isNullOrBlank()) {
                return "当前应用没有提供可用的节点文字，系统截图也无法取得或视觉模型未能识别。截图没有保存到文件。"
            }
        }

        repeat(6) {
            val prompt = buildString {
                appendLine("用户希望在当前 Android 应用中完成：")
                appendLine(task)
                if (!visualFallback) {
                    appendLine("当前前台应用包名：" + snapshot?.packageName.orEmpty())
                    appendLine("当前无障碍节点树 JSON：")
                    appendLine(snapshot?.toModelJson().orEmpty())
                } else {
                    appendLine("无障碍节点不可用，以下内容来自本轮临时截图的本地视觉理解：")
                    appendLine(visualDescription.orEmpty())
                }
                appendLine("只输出严格 JSON，且每次只执行一个最小动作：")
                appendLine("""{"guide_actions":[{"type":"click_node","path":"0.1"}],"message":"状态","done":false}""")
                appendLine("有节点时可用 click_node、long_click_node、scroll_forward、scroll_backward、set_text、global_back。")
                appendLine("只有视觉兜底模式可用 tap_at {x,y} 或 swipe {start_x,start_y,end_x,end_y,duration_ms}，坐标按屏幕像素。")
                appendLine("不要发送消息、支付、转账、购买、删除、提交订单或修改账号安全设置。")
                appendLine("若任务完成，返回空 guide_actions，并设置 done=true。")
            }

            val next = parseEnvelope(engine.generate(prompt).text)
                ?: return "模型没有返回有效的节点操作指令，已停止操作。"
            if (next.actions.isEmpty()) return next.message.ifBlank { "已停止：模型未请求进一步操作。" }

            val step = next.actions.first()
            val succeeded = when (step.optString("type")) {
                "click_node" -> accessibilityBridgeClient.performNodeAction(step.optString("path"), "click", expectedPackage = snapshot?.packageName)
                "long_click_node" -> accessibilityBridgeClient.performNodeAction(step.optString("path"), "long_click", expectedPackage = snapshot?.packageName)
                "scroll_forward" -> accessibilityBridgeClient.performNodeAction(step.optString("path"), "scroll_forward", expectedPackage = snapshot?.packageName)
                "scroll_backward" -> accessibilityBridgeClient.performNodeAction(step.optString("path"), "scroll_backward", expectedPackage = snapshot?.packageName)
                "set_text" -> accessibilityBridgeClient.performNodeAction(
                    step.optString("path"), "set_text", step.optString("text"),
                    expectedPackage = snapshot?.packageName
                )
                "global_back" -> accessibilityBridgeClient.performGlobalBack()
                "tap_at" -> accessibilityBridgeClient.performTap(
                    step.optDouble("x", -1.0).toFloat(),
                    step.optDouble("y", -1.0).toFloat(),
                    expectedPackage = snapshot?.packageName
                )
                "swipe" -> accessibilityBridgeClient.performSwipe(
                    step.optDouble("start_x", -1.0).toFloat(),
                    step.optDouble("start_y", -1.0).toFloat(),
                    step.optDouble("end_x", -1.0).toFloat(),
                    step.optDouble("end_y", -1.0).toFloat(),
                    step.optLong("duration_ms", 400L),
                    expectedPackage = snapshot?.packageName
                )
                else -> false
            }
            if (!succeeded) {
                return "界面操作已停止：控件不存在、不可操作，或系统没有接受该手势。"
            }
            if (next.done) return next.message.ifBlank { "已完成请求的界面操作。" }

            delay(250L)
            val nextSnapshot = accessibilityBridgeClient.readActiveWindowSnapshot()
                ?.let(AccessibilityWindowSnapshot::fromModelJson)
                ?: return "操作后无法重新读取当前窗口，已停止。"
            snapshot = nextSnapshot
            visualFallback = nextSnapshot.nodes.isEmpty() || nextSnapshot.readableTextCount == 0
            if (visualFallback) {
                visualDescription = accessibilityBridgeClient.withEphemeralScreenshot { png ->
                    engine.understandScreenshot(task, png)
                }
                if (visualDescription.isNullOrBlank()) {
                    return "操作后页面没有提供可用节点信息，截图备用通道也无法识别，已停止。临时截图未写入文件。"
                }
            } else {
                visualDescription = null
            }
        }
        return "已达到单次操作步数上限，已停止操作。"
    }

    private fun isConsequentialTask(task: String): Boolean {
        val value = task.lowercase()
        return CONSEQUENTIAL_TERMS.any(value::contains)
    }

    private data class ActionEnvelope(
        val actions: List<JSONObject>,
        val message: String,
        val done: Boolean,
        val reasoningSummary: String
    )

    private fun looksLikeActionRequest(output: String): Boolean {
        val value = output.lowercase()
        return listOf(
            "guide_actions", "\"actions\"", "\"launch_app\"", "\"open_app\"",
            "\"start_app\"", "\"inspect_and_interact\""
        ).any(value::contains)
    }

    private fun extractJsonObject(output: String): JSONObject? {
        if (output.length > MAX_ACTION_JSON_CHARS) return null
        var candidateStart = output.indexOf('{')
        while (candidateStart >= 0) {
            var depth = 0
            var inString = false
            var escaped = false
            for (index in candidateStart until output.length) {
                val char = output[index]
                if (inString) {
                    when {
                        escaped -> escaped = false
                        char == '\\' -> escaped = true
                        char == '"' -> inString = false
                    }
                } else {
                    when (char) {
                        '"' -> inString = true
                        '{' -> depth++
                        '}' -> {
                            depth--
                            if (depth == 0) {
                                val parsed = runCatching {
                                    JSONObject(output.substring(candidateStart, index + 1))
                                }.getOrNull()
                                if (parsed != null) return parsed
                                break
                            }
                        }
                    }
                }
            }
            candidateStart = output.indexOf('{', candidateStart + 1)
        }
        return null
    }

    private fun parseEnvelope(output: String): ActionEnvelope? {
        val json = extractJsonObject(output) ?: return null
        val array = json.optJSONArray("guide_actions") ?: json.optJSONArray("actions")
        val actions = ArrayList<JSONObject>()
        if (array != null) {
            val actionCount = minOf(array.length(), MAX_ACTIONS_PER_TURN + 1)
            for (index in 0 until actionCount) {
                array.optJSONObject(index)?.let(actions::add)
            }
        } else {
            json.optJSONObject("action")?.let(actions::add)
            if (actions.isEmpty() && json.has("type")) actions += json
        }
        if (actions.isEmpty() && !json.has("message") && !json.has("reasoning_summary")) return null
        return ActionEnvelope(
            actions = actions,
            message = json.optString("message", ""),
            done = json.optBoolean("done", false),
            reasoningSummary = json.optString("reasoning_summary", "").take(240)
        )
    }
}
