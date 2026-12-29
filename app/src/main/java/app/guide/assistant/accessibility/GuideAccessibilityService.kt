package app.guide.assistant.accessibility

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.view.accessibility.AccessibilityManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Path
import android.accessibilityservice.GestureDescription
import android.os.Bundle
import android.provider.Settings
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import kotlin.coroutines.resume

data class AccessibilityNodeSnapshot(
    val path: String,
    val text: String,
    val contentDescription: String,
    val className: String,
    val viewId: String,
    val clickable: Boolean,
    val editable: Boolean,
    val scrollable: Boolean,
    val enabled: Boolean,
    val bounds: String
)

data class AccessibilityWindowSnapshot(
    val packageName: String,
    val nodes: List<AccessibilityNodeSnapshot>
) {
    val readableTextCount: Int
        get() = nodes.count { it.text.isNotBlank() || it.contentDescription.isNotBlank() }

    fun toModelJson(): String {
        val array = JSONArray()
        nodes.forEach { node ->
            array.put(
                JSONObject()
                    .put("path", node.path)
                    .put("text", node.text)
                    .put("description", node.contentDescription)
                    .put("class", node.className)
                    .put("view_id", node.viewId)
                    .put("clickable", node.clickable)
                    .put("editable", node.editable)
                    .put("scrollable", node.scrollable)
                    .put("enabled", node.enabled)
                    .put("bounds", node.bounds)
            )
        }
        return JSONObject()
            .put("package", packageName)
            .put("readable_text_count", readableTextCount)
            .put("nodes", array)
            .toString()
    }

    companion object {
        fun fromModelJson(value: String): AccessibilityWindowSnapshot? = runCatching {
            val root = JSONObject(value)
            val array = root.optJSONArray("nodes") ?: JSONArray()
            val parsed = ArrayList<AccessibilityNodeSnapshot>(array.length())
            for (index in 0 until array.length()) {
                val item = array.optJSONObject(index) ?: continue
                parsed += AccessibilityNodeSnapshot(
                    path = item.optString("path"),
                    text = item.optString("text"),
                    contentDescription = item.optString("description"),
                    className = item.optString("class"),
                    viewId = item.optString("view_id"),
                    clickable = item.optBoolean("clickable"),
                    editable = item.optBoolean("editable"),
                    scrollable = item.optBoolean("scrollable"),
                    enabled = item.optBoolean("enabled"),
                    bounds = item.optString("bounds")
                )
            }
            AccessibilityWindowSnapshot(root.optString("package"), parsed)
        }.getOrNull()
    }
}

/**
 * The active window is read only on demand for an explicit phone-interaction request.
 * Screenshot bytes are never written to files, MediaStore or shared storage.
 */
class GuideAccessibilityService : AccessibilityService() {
    companion object {
        @Volatile private var activeService: GuideAccessibilityService? = null

        /**
         * Reads the user's persisted Android accessibility setting, not this app process's
         * in-memory service reference. Killing Guide from Recents must not be interpreted as
         * the user having revoked accessibility authorization.
         */
        fun isEnabled(context: Context): Boolean {
            val resolver = context.contentResolver
            val target = ComponentName(context, GuideAccessibilityService::class.java)
            val masterEnabled = Settings.Secure.getInt(
                resolver,
                Settings.Secure.ACCESSIBILITY_ENABLED,
                0
            ) == 1

            val enabledComponents = Settings.Secure.getString(
                resolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            ).orEmpty()

            val listedInSecureSettings = enabledComponents.split(':').any { flattened ->
                val component = ComponentName.unflattenFromString(flattened.trim())
                    ?: return@any false
                val componentClass = if (component.className.startsWith(".")) {
                    component.packageName + component.className
                } else {
                    component.className
                }
                component.packageName == target.packageName &&
                    componentClass == target.className
            }

            val manager = context.getSystemService(Context.ACCESSIBILITY_SERVICE) as? AccessibilityManager
            val listedByManager = manager
                ?.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
                ?.any { info ->
                    val serviceInfo = info.resolveInfo?.serviceInfo ?: return@any false
                    serviceInfo.packageName == target.packageName &&
                        serviceInfo.name == target.className
                } == true

            return (masterEnabled && listedInSecureSettings) || listedByManager
        }

        enum class ConnectionState { NOT_ENABLED, AUTHORIZED_DISCONNECTED, INSTANCE_PRESENT }

        fun connectionState(context: Context): ConnectionState {
            if (!isEnabled(context)) return ConnectionState.NOT_ENABLED
            return if (activeService != null) ConnectionState.INSTANCE_PRESENT
            else ConnectionState.AUTHORIZED_DISCONNECTED
        }

        fun isConnected(): Boolean = activeService != null

        fun current(): GuideAccessibilityService? = activeService
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        activeService = this
        GuideAccessibilityLifecycleLog.record(this, "accessibility:onServiceConnected")

        // Android owns this service's lifecycle and may bind/rebind it after reboot or
        // process recreation. Honor that system connection. Restore the keepalive only when
        // Guide was explicitly activated before and the user authorization is still enabled.
        if (isEnabled(this) && AccessibilityUserActivation.isActivated(this)) {
            AccessibilityKeepAliveService.sync(this, enabled = true)
        } else {
            GuideAccessibilityLifecycleLog.record(
                this,
                "accessibility:keepalive_start_skipped user_activated=" +
                    AccessibilityUserActivation.isActivated(this)
            )
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Do not collect event text. Read the active node tree only when explicitly requested.
    }

    override fun onInterrupt() {
        GuideAccessibilityLifecycleLog.record(this, "accessibility:onInterrupt")
    }

    override fun onUnbind(intent: Intent?): Boolean {
        GuideAccessibilityLifecycleLog.record(this, "accessibility:onUnbind")
        if (activeService === this) activeService = null

        // Revoking the system accessibility permission is the explicit stop action for this
        // feature. Clear activation so a later system rebind cannot silently reactivate it.
        if (!isEnabled(this)) {
            val cleared = AccessibilityUserActivation.setActivated(this, false)
            GuideAccessibilityLifecycleLog.record(
                this,
                "accessibility:user_permission_revoked activation_cleared=$cleared"
            )
            AccessibilityKeepAliveService.sync(this, enabled = false)
        }
        return super.onUnbind(intent)
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        GuideAccessibilityLifecycleLog.record(this, "accessibility:onTaskRemoved")
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        GuideAccessibilityLifecycleLog.record(this, "accessibility:onDestroy")
        if (activeService === this) activeService = null
        super.onDestroy()
    }

    fun readActiveWindowSnapshot(): AccessibilityWindowSnapshot? {
        val root = rootInActiveWindow ?: return null
        val output = ArrayList<AccessibilityNodeSnapshot>(96)
        collectNodes(root, "", 0, output)
        return AccessibilityWindowSnapshot(root.packageName?.toString().orEmpty(), output)
    }

    private fun collectNodes(
        node: AccessibilityNodeInfo,
        path: String,
        depth: Int,
        output: MutableList<AccessibilityNodeSnapshot>
    ) {
        if (depth > 16 || output.size >= 450 || !node.isVisibleToUser) return

        val password = node.isPassword
        val text = if (password) "" else node.text?.toString().orEmpty().take(240)
        val description = if (password) "" else node.contentDescription?.toString().orEmpty().take(240)
        val className = node.className?.toString().orEmpty()
        val viewId = node.viewIdResourceName.orEmpty().take(180)
        val bounds = android.graphics.Rect().also(node::getBoundsInScreen)

        if (text.isNotBlank() || description.isNotBlank() || node.isClickable ||
            node.isEditable || node.isScrollable || viewId.isNotBlank()
        ) {
            output += AccessibilityNodeSnapshot(
                path, text, description, className, viewId,
                node.isClickable, node.isEditable, node.isScrollable, node.isEnabled,
                "${bounds.left},${bounds.top},${bounds.right},${bounds.bottom}"
            )
        }

        for (index in 0 until node.childCount) {
            if (output.size >= 450) break
            val child = node.getChild(index) ?: continue
            val childPath = if (path.isEmpty()) index.toString() else "$path.$index"
            collectNodes(child, childPath, depth + 1, output)
        }
    }

    fun performNodeAction(path: String, action: String, text: String? = null): Boolean {
        val root = rootInActiveWindow ?: return false
        var target = root

        if (path.isNotBlank() && path != "root") {
            val parts = path.split('.')
            val indices = parts.mapNotNull(String::toIntOrNull)
            if (indices.size != parts.size) return false
            for (index in indices) target = target.getChild(index) ?: return false
        }

        if (target.isPassword) return false
        val label = (target.text?.toString().orEmpty() + " " +
            target.contentDescription?.toString().orEmpty()).lowercase()
        val protectedTerms = listOf(
            "支付", "付款", "转账", "购买", "删除", "发送", "提交订单",
            "pay", "payment", "transfer", "purchase", "delete", "send"
        )
        if (protectedTerms.any { label.contains(it) }) return false

        return when (action.lowercase()) {
            "click" -> target.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            "long_click" -> target.performAction(AccessibilityNodeInfo.ACTION_LONG_CLICK)
            "scroll_forward" -> target.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
            "scroll_backward" -> target.performAction(AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD)
            "set_text" -> {
                if (!target.isEditable || text == null) false
                else {
                    val args = Bundle().apply {
                        putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
                    }
                    target.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
                }
            }
            else -> false
        }
    }

    fun performGlobalBack(): Boolean = performGlobalAction(GLOBAL_ACTION_BACK)

    fun performTap(x: Float, y: Float): Boolean {
        val metrics = resources.displayMetrics
        if (x !in 0f..metrics.widthPixels.toFloat() ||
            y !in 0f..metrics.heightPixels.toFloat()
        ) return false
        val path = Path().apply { moveTo(x, y) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, 90))
            .build()
        return dispatchGesture(gesture, null, null)
    }

    fun performSwipe(
        startX: Float, startY: Float, endX: Float, endY: Float, durationMs: Long
    ): Boolean {
        val metrics = resources.displayMetrics
        val maxX = metrics.widthPixels.toFloat()
        val maxY = metrics.heightPixels.toFloat()
        val coordinates = listOf(startX, startY, endX, endY)
        if (coordinates.any { !it.isFinite() } ||
            startX !in 0f..maxX || endX !in 0f..maxX ||
            startY !in 0f..maxY || endY !in 0f..maxY
        ) return false
        val path = Path().apply {
            moveTo(startX, startY)
            lineTo(endX, endY)
        }
        val gesture = GestureDescription.Builder()
            .addStroke(
                GestureDescription.StrokeDescription(
                    path, 0, durationMs.coerceIn(120L, 1_500L)
                )
            )
            .build()
        return dispatchGesture(gesture, null, null)
    }

    /**
     * The image exists as a RAM byte array only. It is zero-filled after the consumer returns.
     */
    suspend fun <T> withEphemeralScreenshot(consumer: suspend (ByteArray) -> T): T? {
        val bytes = withTimeoutOrNull(10_000L) { captureScreenshotBytes() } ?: return null
        return try {
            consumer(bytes)
        } finally {
            bytes.fill(0)
        }
    }

    private suspend fun captureScreenshotBytes(): ByteArray? =
        suspendCancellableCoroutine { continuation ->
            try {
                takeScreenshot(
                    Display.DEFAULT_DISPLAY,
                    mainExecutor,
                    object : TakeScreenshotCallback {
                        override fun onSuccess(screenshot: ScreenshotResult) {
                            val hardwareBuffer = screenshot.hardwareBuffer
                            var wrappedBitmap: Bitmap? = null
                            var softwareBitmap: Bitmap? = null
                            var scaledBitmap: Bitmap? = null
                            val bytes = try {
                                wrappedBitmap = Bitmap.wrapHardwareBuffer(hardwareBuffer, screenshot.colorSpace)
                                softwareBitmap = wrappedBitmap?.copy(Bitmap.Config.ARGB_8888, true)
                                softwareBitmap?.let { bitmap ->
                                    // Keep screenshot IPC and visual-model memory bounded on high-density phones.
                                    val maxDimension = maxOf(bitmap.width, bitmap.height)
                                    val exportBitmap = if (maxDimension > 2_048) {
                                        val scale = 2_048f / maxDimension.toFloat()
                                        val targetWidth = (bitmap.width * scale).toInt().coerceAtLeast(1)
                                        val targetHeight = (bitmap.height * scale).toInt().coerceAtLeast(1)
                                        Bitmap.createScaledBitmap(bitmap, targetWidth, targetHeight, true).also { reduced ->
                                            scaledBitmap = reduced
                                            runCatching { bitmap.eraseColor(android.graphics.Color.TRANSPARENT) }
                                            bitmap.recycle()
                                            softwareBitmap = null
                                        }
                                    } else {
                                        bitmap
                                    }
                                    WipingByteArrayOutputStream().use { output ->
                                        exportBitmap.compress(Bitmap.CompressFormat.PNG, 100, output)
                                        output.copyAndWipe()
                                    }
                                }
                            } catch (_: Exception) {
                                null
                            } finally {
                                scaledBitmap?.let { bitmap ->
                                    runCatching { bitmap.eraseColor(android.graphics.Color.TRANSPARENT) }
                                    bitmap.recycle()
                                }
                                softwareBitmap?.let { bitmap ->
                                    runCatching { bitmap.eraseColor(android.graphics.Color.TRANSPARENT) }
                                    bitmap.recycle()
                                }
                                wrappedBitmap?.recycle()
                                hardwareBuffer.close()
                            }

                            if (continuation.isActive) continuation.resume(bytes)
                            else bytes?.fill(0)
                        }

                        override fun onFailure(errorCode: Int) {
                            if (continuation.isActive) continuation.resume(null)
                        }
                    }
                )
            } catch (_: Exception) {
                if (continuation.isActive) continuation.resume(null)
            }
        }
}


private class WipingByteArrayOutputStream : ByteArrayOutputStream() {
    fun copyAndWipe(): ByteArray {
        val result = toByteArray()
        buf.fill(0)
        reset()
        return result
    }

    override fun close() {
        buf.fill(0)
        reset()
    }
}
