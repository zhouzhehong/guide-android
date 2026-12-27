package app.guide.assistant.system

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.AlarmClock
import android.provider.Settings
import app.guide.assistant.accessibility.AccessibilityWindowSnapshot
import app.guide.assistant.accessibility.GuideAccessibilityService
import app.guide.assistant.model.MnnLocalEngine
import kotlinx.coroutines.delay
import org.json.JSONObject

/** A limited bridge from model-planned actions to Android APIs. */
class GuideActionDispatcher(context: Context) {
    private val appContext = context.applicationContext
    private val packageManager = appContext.packageManager

    suspend fun dispatch(modelOutput: String, engine: MnnLocalEngine): String? {
        val envelope = parseEnvelope(modelOutput) ?: return null
        val results = mutableListOf<String>()

        for (action in envelope.actions) {
            when (action.optString("type")) {
                "launch_app" -> {
                    results += launchApp(action.optString("app").trim())
                    delay(400)
                }
                "set_alarm" -> results += setAlarm(action)
                "set_timer" -> results += setTimer(action)
                "open_settings" -> results += openSettings(action.optString("setting"))
                "inspect_and_interact" -> results += inspectAndInteract(action.optString("task"), engine)
                else -> results += "未执行不支持的操作类型。"
            }
        }

        return buildString {
            if (envelope.message.isNotBlank()) append(envelope.message.trim())
            results.filter { it.isNotBlank() }.forEach {
                if (isNotEmpty()) append("\n")
                append(it)
            }
        }.ifBlank { "操作请求已处理。" }
    }

    private data class LauncherTarget(val label: String, val packageName: String, val activityName: String)

    private fun findLauncherTargets(): List<LauncherTarget> {
        val query = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return packageManager.queryIntentActivities(query, PackageManager.ResolveInfoFlags.of(0L))
            .mapNotNull { info ->
                val ai = info.activityInfo ?: return@mapNotNull null
                LauncherTarget(info.loadLabel(packageManager)?.toString().orEmpty(), ai.packageName, ai.name)
            }.distinctBy { it.packageName }
    }

    private fun launchApp(appName: String): String {
        if (appName.isBlank()) return "没有识别到要打开的应用名称。"
        val targets = findLauncherTargets()
        val exact = targets.filter { it.label.equals(appName, ignoreCase = true) }
        val matches = if (exact.isNotEmpty()) exact else targets.filter {
            it.label.contains(appName, ignoreCase = true) || appName.contains(it.label, ignoreCase = true)
        }
        if (matches.isEmpty()) return "没有找到名为“$appName”的可启动应用。"
        if (matches.size > 1) {
            return "“$appName”匹配到多个应用：" + matches.take(5).joinToString("、") { it.label } + "。请明确要打开哪一个。"
        }

        val target = matches.single()
        return try {
            val intent = Intent(Intent.ACTION_MAIN)
                .addCategory(Intent.CATEGORY_LAUNCHER)
                .setComponent(ComponentName(target.packageName, target.activityName))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            appContext.startActivity(intent)
            "已请求 Android 启动：${target.label}。"
        } catch (error: Exception) {
            "启动“${target.label}”失败：${error.javaClass.simpleName}。"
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
        "已调用 Android 系统接口打开$description；最终设置由系统界面完成。"
    } catch (error: Exception) {
        "无法打开$description：${error.javaClass.simpleName}。"
    }

    private suspend fun inspectAndInteract(task: String, engine: MnnLocalEngine): String {
        if (task.isBlank()) return "没有提供应用内操作目标。"
        delay(900)

        var service = GuideAccessibilityService.current()
        repeat(12) {
            if (service == null) {
                delay(250)
                service = GuideAccessibilityService.current()
            }
        }
        if (service == null) return "无障碍服务尚未取得连接，请确认服务仍处于开启状态。"

        var snapshot: AccessibilityWindowSnapshot = service?.readActiveWindowSnapshot()
            ?: return "无障碍服务无法读取当前窗口，请确认目标应用仍在前台。"
        if (snapshot.nodes.isEmpty() || snapshot.readableTextCount == 0) {
            return "当前应用没有提供可用的无障碍节点文字。截图备用采集接口已准备，但 MNN 视觉理解链路尚未接通，因此没有获取或保存截图，也没有伪造识别结果。"
        }

        repeat(6) {
            val prompt = buildString {
                appendLine("用户希望在当前 Android 应用中完成：")
                appendLine(task)
                appendLine("当前前台应用包名：${snapshot.packageName}")
                appendLine("当前无障碍节点树 JSON：")
                appendLine(snapshot.toModelJson())
                appendLine("请只根据节点规划下一步，只输出严格 JSON：")
                appendLine("""{"guide_actions":[{"type":"click_node","path":"0.1"}],"message":"状态","done":false}""")
                appendLine("每次只给一个节点操作。支持 click_node、long_click_node、scroll_forward、scroll_backward、set_text、global_back。")
                appendLine("不要尝试发送消息、支付、转账、购买、删除、提交订单或修改账号安全设置。")
                appendLine("若任务完成，返回空 guide_actions 并设置 done=true。")
            }

            val next = parseEnvelope(engine.generate(prompt).text)
                ?: return "模型没有返回有效的节点操作指令，已停止操作。"
            if (next.actions.isEmpty()) return next.message.ifBlank { "已停止：模型未请求进一步操作。" }

            val step = next.actions.first()
            val succeeded = when (step.optString("type")) {
                "click_node" -> service?.performNodeAction(step.optString("path"), "click") == true
                "long_click_node" -> service?.performNodeAction(step.optString("path"), "long_click") == true
                "scroll_forward" -> service?.performNodeAction(step.optString("path"), "scroll_forward") == true
                "scroll_backward" -> service?.performNodeAction(step.optString("path"), "scroll_backward") == true
                "set_text" -> service?.performNodeAction(step.optString("path"), "set_text", step.optString("text")) == true
                "global_back" -> service?.performGlobalBack() == true
                else -> false
            }
            if (!succeeded) {
                return "界面操作已停止：控件不存在、不可操作，或属于需要用户亲自确认的敏感操作。"
            }
            if (next.done) return next.message.ifBlank { "已完成请求的界面操作。" }

            delay(550)
            service = GuideAccessibilityService.current()
            snapshot = service?.readActiveWindowSnapshot()
                ?: return "操作后无法重新读取当前窗口，已停止。"
            if (snapshot.nodes.isEmpty() || snapshot.readableTextCount == 0) {
                return "当前页面不再提供可用节点文字。截图视觉识别尚未接通，已停止且未保存屏幕图像。"
            }
        }
        return "已达到单次操作步数上限，已停止操作。"
    }

    private data class ActionEnvelope(
        val actions: List<JSONObject>,
        val message: String,
        val done: Boolean
    )

    private fun parseEnvelope(output: String): ActionEnvelope? {
        val start = output.indexOf('{')
        val end = output.lastIndexOf('}')
        if (start < 0 || end <= start) return null
        return runCatching {
            val json = JSONObject(output.substring(start, end + 1))
            val array = json.optJSONArray("guide_actions") ?: json.optJSONArray("actions") ?: return null
            val actions = ArrayList<JSONObject>(array.length())
            for (index in 0 until array.length()) array.optJSONObject(index)?.let(actions::add)
            ActionEnvelope(actions, json.optString("message", ""), json.optBoolean("done", false))
        }.getOrNull()
    }
}
