package app.guide.assistant.system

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
    private val packageManager = appContext.packageManager
    private val nextEventId = AtomicLong(1L)

    private companion object {
        const val MAX_ACTIONS_PER_TURN = 8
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
        val envelope = parseEnvelope(modelOutput) ?: return null
        envelope.reasoningSummary.takeIf { it.isNotBlank() }?.let(onProcessSummary)
        val actionCount = minOf(envelope.actions.size, MAX_ACTIONS_PER_TURN)
        val results = ArrayList<String>(actionCount)

        for (index in 0 until actionCount) {
            val action = envelope.actions[index]
            val result = when (action.optString("type")) {
                "launch_app" -> track(
                    "打开应用",
                    "通过 Android 启动指定应用",
                    onToolEvent
                ) { launchApp(action.optString("app").trim()) }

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

    private fun launchApp(appName: String): String {
        if (appName.isBlank()) return "没有识别到要打开的应用名称。"
        val targets = findLauncherTargets()
        val exact = targets.filter { it.label.equals(appName, ignoreCase = true) }
        val matches = if (exact.isNotEmpty()) exact else targets.filter {
            it.label.contains(appName, ignoreCase = true) ||
                appName.contains(it.label, ignoreCase = true)
        }
        if (matches.isEmpty()) return "没有找到名为“" + appName + "”的可启动应用。"
        if (matches.size > 1) {
            return "“" + appName + "”匹配到多个应用：" +
                matches.take(5).joinToString("、") { it.label } +
                "。请明确要打开哪一个。"
        }

        val target = matches.single()
        return try {
            val intent = Intent(Intent.ACTION_MAIN)
                .addCategory(Intent.CATEGORY_LAUNCHER)
                .setComponent(ComponentName(target.packageName, target.activityName))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            appContext.startActivity(intent)
            "已请求 Android 启动：" + target.label + "。"
        } catch (error: Exception) {
            "启动“" + target.label + "”失败：" + error.javaClass.simpleName + "。"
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
                "click_node" -> accessibilityBridgeClient.performNodeAction(step.optString("path"), "click")
                "long_click_node" -> accessibilityBridgeClient.performNodeAction(step.optString("path"), "long_click")
                "scroll_forward" -> accessibilityBridgeClient.performNodeAction(step.optString("path"), "scroll_forward")
                "scroll_backward" -> accessibilityBridgeClient.performNodeAction(step.optString("path"), "scroll_backward")
                "set_text" -> accessibilityBridgeClient.performNodeAction(
                    step.optString("path"), "set_text", step.optString("text")
                )
                "global_back" -> accessibilityBridgeClient.performGlobalBack()
                "tap_at" -> accessibilityBridgeClient.performTap(
                    step.optDouble("x", -1.0).toFloat(),
                    step.optDouble("y", -1.0).toFloat()
                )
                "swipe" -> accessibilityBridgeClient.performSwipe(
                    step.optDouble("start_x", -1.0).toFloat(),
                    step.optDouble("start_y", -1.0).toFloat(),
                    step.optDouble("end_x", -1.0).toFloat(),
                    step.optDouble("end_y", -1.0).toFloat(),
                    step.optLong("duration_ms", 400L)
                )
                else -> false
            }
            if (!succeeded) {
                return "界面操作已停止：控件不存在、不可操作，或系统没有接受该手势。"
            }
            if (next.done) return next.message.ifBlank { "已完成请求的界面操作。" }

            delay(650L)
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

    private fun parseEnvelope(output: String): ActionEnvelope? {
        if (output.length > MAX_ACTION_JSON_CHARS) return null
        val start = output.indexOf('{')
        val end = output.lastIndexOf('}')
        if (start < 0 || end <= start) return null
        return runCatching {
            val json = JSONObject(output.substring(start, end + 1))
            val array = json.optJSONArray("guide_actions") ?: json.optJSONArray("actions") ?: return null
            val actionCount = minOf(array.length(), MAX_ACTIONS_PER_TURN + 1)
            val actions = ArrayList<JSONObject>(actionCount)
            for (index in 0 until actionCount) {
                array.optJSONObject(index)?.let(actions::add)
            }
            ActionEnvelope(
                actions = actions,
                message = json.optString("message", ""),
                done = json.optBoolean("done", false),
                reasoningSummary = json.optString("reasoning_summary", "").take(240)
            )
        }.getOrNull()
    }
}
