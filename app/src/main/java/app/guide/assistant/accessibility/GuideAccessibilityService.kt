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
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.Process
import android.provider.Settings
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import android.graphics.Rect
import java.util.concurrent.CountDownLatch
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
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
    private val gestureThread = HandlerThread("guide-a11y-gesture").apply { start() }
    private val gestureHandler = Handler(gestureThread.looper)
    private val glowHandler = Handler(Looper.getMainLooper())
    private val glowLeaseExpiry = Runnable { setTaskGlow(false) }
    private val foregroundWaiters = CopyOnWriteArrayList<(String?) -> Unit>()
    private var edgeGlowOverlay: GuideEdgeGlowOverlay? = null
    @Volatile private var taskGlowActive = false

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

        // The Activity starts the foreground service while visible. Also make a best-effort
        // start after Android reconnects the accessibility service while the Activity is
        // absent, so a recovered :a11y process can restore its foreground-service status.
        // Android 12+ may reject background FGS starts; sync() records that failure and this
        // callback must never interfere with the system-managed accessibility connection.
        if (isEnabled(this)) {
            AccessibilityKeepAliveService.sync(this, enabled = true)
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Never collect event text. Only inspect windows while an app-handoff waiter exists.
        if (event == null || foregroundWaiters.isEmpty()) return
        if (event.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED &&
            event.eventType != AccessibilityEvent.TYPE_WINDOWS_CHANGED
        ) return

        // Do not treat the event's packageName as foreground proof: it may arrive
        // before WindowManager publishes the target app's active window.
        val foreground = currentForegroundPackage()
        foregroundWaiters.forEach { waiter -> runCatching { waiter(foreground) } }
    }

    private fun currentForegroundPackage(): String? {
        val currentWindows = runCatching { windows.sortedByDescending { it.layer } }.getOrDefault(emptyList())
        val active = currentWindows.firstOrNull {
            (it.isFocused || it.isActive) &&
                (it.type == AccessibilityWindowInfo.TYPE_APPLICATION || it.type == AccessibilityWindowInfo.TYPE_SYSTEM)
        } ?: currentWindows.firstOrNull {
            it.type == AccessibilityWindowInfo.TYPE_APPLICATION
        }
        return runCatching { active?.root?.packageName?.toString() }.getOrNull()
            ?.takeIf(String::isNotBlank)
    }

    /**
     * Wait for Android's actual foreground window to become [expectedPackage]. This is event-driven;
     * it avoids racing inspectAndInteract against the asynchronous Activity task switch.
     */
    suspend fun awaitForegroundPackage(expectedPackage: String, timeoutMs: Long = 5_000L): Boolean {
        if (expectedPackage.isBlank()) return false
        if (currentForegroundPackage() == expectedPackage) return true
        return withTimeoutOrNull(timeoutMs) {
            suspendCancellableCoroutine { continuation ->
                lateinit var waiter: (String?) -> Unit
                waiter = { packageName ->
                    if (packageName == expectedPackage && continuation.isActive) {
                        foregroundWaiters.remove(waiter)
                        continuation.resume(true)
                    }
                }
                foregroundWaiters.add(waiter)
                continuation.invokeOnCancellation { foregroundWaiters.remove(waiter) }
                // Close the race between the first read and registering the listener.
                waiter(currentForegroundPackage())
            }
        } == true
    }

    fun setTaskGlow(active: Boolean) {
        taskGlowActive = active
        glowHandler.removeCallbacks(glowLeaseExpiry)
        if (active) {
            val overlay = edgeGlowOverlay ?: GuideEdgeGlowOverlay(this).also { edgeGlowOverlay = it }
            overlay.show()
            // If the UI process dies before sending the matching stop command, do not
            // leave the edge layer stuck on indefinitely.
            glowHandler.postDelayed(glowLeaseExpiry, 120_000L)
        } else {
            edgeGlowOverlay?.hide()
            edgeGlowOverlay = null
        }
    }

    override fun onInterrupt() {
        GuideAccessibilityLifecycleLog.record(this, "accessibility:onInterrupt")
    }

    override fun onUnbind(intent: Intent?): Boolean {
        GuideAccessibilityLifecycleLog.record(this, "accessibility:onUnbind")
        if (activeService === this) activeService = null
        return super.onUnbind(intent)
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        GuideAccessibilityLifecycleLog.record(this, "accessibility:onTaskRemoved")
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        GuideAccessibilityLifecycleLog.record(this, "accessibility:onDestroy")
        setTaskGlow(false)
        glowHandler.removeCallbacks(glowLeaseExpiry)
        foregroundWaiters.clear()
        gestureThread.quitSafely()
        if (activeService === this) activeService = null
        super.onDestroy()
    }

    private fun activeWindowRoot(): AccessibilityNodeInfo? {
        runCatching { rootInActiveWindow }
            .getOrNull()
            ?.takeIf { runCatching { it.isVisibleToUser && !it.packageName.isNullOrEmpty() }.getOrDefault(false) }
            ?.let { return it }

        val currentWindows = runCatching { windows.sortedByDescending { it.layer } }.getOrDefault(emptyList())
        val ordered = currentWindows.filter {
            it.type == AccessibilityWindowInfo.TYPE_APPLICATION || it.type == AccessibilityWindowInfo.TYPE_SYSTEM
        }.sortedWith(
            compareByDescending<AccessibilityWindowInfo> { it.isFocused }
                .thenByDescending { it.isActive }
                .thenByDescending { it.layer }
        )
        for (window in ordered) {
            val root = runCatching { window.root }.getOrNull() ?: continue
            if (runCatching { root.isVisibleToUser && !root.packageName.isNullOrEmpty() }.getOrDefault(false)) {
                return root
            }
        }
        return null
    }

    fun readActiveWindowSnapshot(): AccessibilityWindowSnapshot? {
        val root = activeWindowRoot() ?: return null
        return runCatching {
            val output = ArrayList<AccessibilityNodeSnapshot>(256)
            collectNodes(root, "", 0, output)
            AccessibilityWindowSnapshot(root.packageName?.toString().orEmpty(), output)
        }.getOrNull()
    }

    private fun collectNodes(
        node: AccessibilityNodeInfo,
        path: String,
        depth: Int,
        output: MutableList<AccessibilityNodeSnapshot>
    ) {
        if (depth > 48 || output.size >= 1_800 || !node.isVisibleToUser) return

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
            if (output.size >= 1_800) break
            val child = node.getChild(index) ?: continue
            val childPath = if (path.isEmpty()) index.toString() else "$path.$index"
            collectNodes(child, childPath, depth + 1, output)
        }
    }

    fun performNodeAction(
        path: String,
        action: String,
        text: String? = null,
        expectedPackage: String? = null
    ): Boolean {
        val root = activeWindowRoot() ?: return false
        val actualPackage = root.packageName?.toString().orEmpty()
        if (!expectedPackage.isNullOrBlank() && actualPackage != expectedPackage) return false

        var target = root
        if (path.isNotBlank() && path != "root") {
            val parts = path.split('.')
            val indices = parts.mapNotNull(String::toIntOrNull)
            if (indices.size != parts.size || indices.any { it < 0 }) return false
            for (index in indices) target = target.getChild(index) ?: return false
        }

        if (!target.isVisibleToUser || !target.isEnabled || target.isPassword) return false

        fun isProtected(node: AccessibilityNodeInfo): Boolean {
            val label = (node.text?.toString().orEmpty() + " " +
                node.contentDescription?.toString().orEmpty()).lowercase()
            val protectedTerms = listOf(
                "支付", "付款", "转账", "购买", "删除", "发送", "提交订单",
                "pay", "payment", "transfer", "purchase", "delete", "send"
            )
            return node.isPassword || protectedTerms.any { label.contains(it) }
        }

        return when (action.lowercase()) {
            "click", "long_click" -> {
                val nativeAction = if (action.equals("long_click", true)) {
                    AccessibilityNodeInfo.ACTION_LONG_CLICK
                } else {
                    AccessibilityNodeInfo.ACTION_CLICK
                }
                if (isProtected(target)) {
                    false
                } else if (target.performAction(nativeAction)) {
                    true
                } else {
                    // Many apps expose a text child inside a clickable row. Match the
                    // visible ancestor before falling back to a coordinate gesture.
                    var parent = target.parent
                    var depth = 0
                    var parentAccepted = false
                    while (parent != null && depth < 4) {
                        if (parent.isVisibleToUser && parent.isEnabled && !isProtected(parent) &&
                            (if (nativeAction == AccessibilityNodeInfo.ACTION_LONG_CLICK) parent.isLongClickable else parent.isClickable)
                        ) {
                            if (parent.performAction(nativeAction)) {
                                parentAccepted = true
                                break
                            }
                        }
                        parent = parent.parent
                        depth++
                    }
                    if (parentAccepted) {
                        true
                    } else {
                        val bounds = Rect().also(target::getBoundsInScreen)
                        if (bounds.isEmpty) false
                        else {
                            val gesture = buildTapGesture(
                                bounds.exactCenterX(),
                                bounds.exactCenterY(),
                                nativeAction == AccessibilityNodeInfo.ACTION_LONG_CLICK
                            ) ?: return false
                            dispatchGestureAndWait(gesture, if (nativeAction == AccessibilityNodeInfo.ACTION_LONG_CLICK) 900L else 120L)
                        }
                    }
                }
            }
            "scroll_forward", "scroll_backward" -> {
                val nativeAction = if (action.equals("scroll_backward", true)) {
                    AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
                } else {
                    AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
                }
                if (target.isScrollable && target.performAction(nativeAction)) {
                    true
                } else {
                    val bounds = Rect().also(target::getBoundsInScreen)
                    if (bounds.width() < 24 || bounds.height() < 48) false
                    else {
                        val centerX = bounds.exactCenterX()
                        val fromY = if (nativeAction == AccessibilityNodeInfo.ACTION_SCROLL_FORWARD) {
                            bounds.bottom - bounds.height() * 0.2f
                        } else {
                            bounds.top + bounds.height() * 0.2f
                        }
                        val toY = if (nativeAction == AccessibilityNodeInfo.ACTION_SCROLL_FORWARD) {
                            bounds.top + bounds.height() * 0.2f
                        } else {
                            bounds.bottom - bounds.height() * 0.2f
                        }
                        val gesture = buildSwipeGesture(centerX, fromY, centerX, toY, 350L) ?: return false
                        dispatchGestureAndWait(gesture, 350L)
                    }
                }
            }
            "set_text" -> {
                if (!target.isEditable || text == null || isProtected(target)) false
                else {
                    val args = Bundle().apply {
                        putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
                    }
                    target.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
                    target.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
                }
            }
            else -> false
        }
    }

    fun performGlobalBack(): Boolean = performGlobalAction(GLOBAL_ACTION_BACK)

    private fun buildTapGesture(x: Float, y: Float, long: Boolean): GestureDescription? {
        val metrics = resources.displayMetrics
        if (!x.isFinite() || !y.isFinite() ||
            x !in 0f..metrics.widthPixels.toFloat() ||
            y !in 0f..metrics.heightPixels.toFloat()
        ) return null
        val path = Path().apply { moveTo(x, y) }
        val duration = if (long) 900L else 90L
        return GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, duration))
            .build()
    }

    private fun buildSwipeGesture(
        startX: Float, startY: Float, endX: Float, endY: Float, durationMs: Long
    ): GestureDescription? {
        val metrics = resources.displayMetrics
        val maxX = metrics.widthPixels.toFloat()
        val maxY = metrics.heightPixels.toFloat()
        val points = listOf(startX, startY, endX, endY)
        if (points.any { !it.isFinite() } ||
            startX !in 0f..maxX || endX !in 0f..maxX ||
            startY !in 0f..maxY || endY !in 0f..maxY
        ) return null
        val path = Path().apply { moveTo(startX, startY); lineTo(endX, endY) }
        return GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, durationMs.coerceIn(120L, 1_500L)))
            .build()
    }

    private fun dispatchGestureAndWait(gesture: GestureDescription, durationMs: Long): Boolean {
        edgeGlowOverlay?.setHidden(true)
        try {
            val latch = CountDownLatch(1)
            var completed = false
            val accepted = dispatchGesture(
                gesture,
                object : AccessibilityService.GestureResultCallback() {
                    override fun onCompleted(gestureDescription: GestureDescription?) {
                        completed = true
                        latch.countDown()
                    }
                    override fun onCancelled(gestureDescription: GestureDescription?) {
                        latch.countDown()
                    }
                },
                gestureHandler
            )
            if (!accepted) return false
            return try {
                latch.await(durationMs + 1_800L, TimeUnit.MILLISECONDS) && completed
            } catch (interrupted: InterruptedException) {
                Thread.currentThread().interrupt()
                false
            }
        } finally {
            edgeGlowOverlay?.setHidden(!taskGlowActive)
        }
    }

    private fun foregroundMatches(expectedPackage: String?): Boolean {
        if (expectedPackage.isNullOrBlank()) return true
        val currentPackage = activeWindowRoot()?.packageName?.toString()
        return currentPackage == expectedPackage
    }

    fun performTap(x: Float, y: Float, expectedPackage: String? = null): Boolean {
        if (!foregroundMatches(expectedPackage)) return false
        val gesture = buildTapGesture(x, y, long = false) ?: return false
        return dispatchGestureAndWait(gesture, 120L)
    }

    fun performSwipe(
        startX: Float,
        startY: Float,
        endX: Float,
        endY: Float,
        durationMs: Long,
        expectedPackage: String? = null
    ): Boolean {
        if (!foregroundMatches(expectedPackage)) return false
        val gesture = buildSwipeGesture(startX, startY, endX, endY, durationMs) ?: return false
        return dispatchGestureAndWait(gesture, durationMs.coerceIn(120L, 1_500L))
    }

    /**
     * The image exists as a RAM byte array only. It is zero-filled after the consumer returns.
     */
    suspend fun <T> withEphemeralScreenshot(consumer: suspend (ByteArray) -> T): T? {
        edgeGlowOverlay?.setHidden(true)
        val bytes = try {
            withTimeoutOrNull(10_000L) { captureScreenshotBytes() }
        } finally {
            edgeGlowOverlay?.setHidden(!taskGlowActive)
        } ?: return null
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
