package app.guide.assistant.accessibility

import android.app.Service
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.ParcelFileDescriptor
import android.os.Process
import android.os.RemoteException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.concurrent.Executors

/**
 * Same-process bridge to the system-bound AccessibilityService.
 *
 * This service and GuideAccessibilityService both live in :a11y. The main UI process talks
 * to this endpoint through Messenger. Large node/screenshot payloads travel through PFD pipes,
 * never through Binder transaction byte arrays.
 */
class AccessibilityBridgeService : Service() {
    companion object {
        const val CMD_STATUS = 1
        const val CMD_READ_SNAPSHOT = 2
        const val CMD_NODE_ACTION = 3
        const val CMD_GLOBAL_BACK = 4
        const val CMD_TAP = 5
        const val CMD_SWIPE = 6
        const val CMD_SCREENSHOT = 7
        const val CMD_WAIT_FOREGROUND_PACKAGE = 8
        const val CMD_TASK_GLOW = 9

        const val KEY_CONNECTED = "connected"
        const val KEY_SERVICE_PID = "service_pid"
        const val KEY_RESULT = "result"
        const val KEY_ERROR = "error"
        const val KEY_PAYLOAD_FD = "payload_fd"
        const val KEY_PATH = "path"
        const val KEY_ACTION = "action"
        const val KEY_TEXT = "text"
        const val KEY_X = "x"
        const val KEY_Y = "y"
        const val KEY_START_X = "start_x"
        const val KEY_START_Y = "start_y"
        const val KEY_END_X = "end_x"
        const val KEY_END_Y = "end_y"
        const val KEY_DURATION = "duration"
        const val KEY_EXPECTED_PACKAGE = "expected_package"
        const val KEY_TIMEOUT_MS = "timeout_ms"
        const val KEY_ACTIVE = "active"
        const val KEY_READABLE_NODE_COUNT = "readable_node_count"
        const val KEY_ACTIVE_PACKAGE = "active_package"
        const val KEY_GESTURES_AVAILABLE = "gestures_available"
    }

    private val ioExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "guide-a11y-pipe").apply { isDaemon = true }
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var messenger: Messenger

    override fun onCreate() {
        super.onCreate()
        messenger = Messenger(IncomingHandler(this))
        GuideAccessibilityLifecycleLog.record(
            this,
            "bridge:onCreate pid=" + Process.myPid() + " pss_kb=" + android.os.Debug.getPss()
        )
    }

    override fun onBind(intent: Intent?): IBinder = messenger.binder

    override fun onDestroy() {
        GuideAccessibilityLifecycleLog.record(this, "bridge:onDestroy pid=" + Process.myPid())
        scope.coroutineContext[kotlinx.coroutines.Job]?.cancel()
        ioExecutor.shutdownNow()
        super.onDestroy()
    }

    private class IncomingHandler(
        private val owner: AccessibilityBridgeService
    ) : Handler(Looper.getMainLooper()) {
        override fun handleMessage(message: Message) {
            owner.handleRequest(message)
        }
    }

    private fun handleRequest(message: Message) {
        val replyTo = message.replyTo ?: return
        val service = GuideAccessibilityService.current()
        when (message.what) {
            CMD_STATUS -> {
                val snapshot = runCatching { service?.readActiveWindowSnapshot() }.getOrNull()
                val data = Bundle().apply {
                    putBoolean(KEY_CONNECTED, service != null)
                    putInt(KEY_SERVICE_PID, if (service != null) Process.myPid() else -1)
                    putInt(KEY_READABLE_NODE_COUNT, snapshot?.nodes?.size ?: 0)
                    putString(KEY_ACTIVE_PACKAGE, snapshot?.packageName.orEmpty())
                    putBoolean(
                        KEY_GESTURES_AVAILABLE,
                        service?.serviceInfo?.let { info ->
                            (info.capabilities and
                                android.accessibilityservice.AccessibilityServiceInfo.CAPABILITY_CAN_PERFORM_GESTURES) != 0
                        } == true
                    )
                }
                sendReply(replyTo, message, data)
            }

            CMD_READ_SNAPSHOT -> {
                val snapshot = runCatching { service?.readActiveWindowSnapshot() }.getOrNull()
                if (snapshot == null) {
                    sendReply(replyTo, message, Bundle().apply {
                        putBoolean(KEY_RESULT, false)
                        putString(KEY_ERROR, "accessibility_service_disconnected")
                    })
                } else {
                    sendUtf8Payload(replyTo, message, snapshot.toModelJson())
                }
            }

            CMD_NODE_ACTION -> {
                val result = runCatching {
                    service?.performNodeAction(
                        message.data.getString(KEY_PATH).orEmpty(),
                        message.data.getString(KEY_ACTION).orEmpty(),
                        message.data.getString(KEY_TEXT),
                        message.data.getString(KEY_EXPECTED_PACKAGE)
                    ) == true
                }.getOrDefault(false)
                sendBoolean(replyTo, message, result)
            }

            CMD_GLOBAL_BACK -> sendBoolean(
                replyTo, message, runCatching { service?.performGlobalBack() == true }.getOrDefault(false)
            )

            CMD_TAP -> sendBoolean(
                replyTo,
                message,
                runCatching {
                    service?.performTap(
                        message.data.getFloat(KEY_X, -1f),
                        message.data.getFloat(KEY_Y, -1f),
                        message.data.getString(KEY_EXPECTED_PACKAGE)
                    ) == true
                }.getOrDefault(false)
            )

            CMD_SWIPE -> sendBoolean(
                replyTo,
                message,
                runCatching {
                    service?.performSwipe(
                        message.data.getFloat(KEY_START_X, -1f),
                        message.data.getFloat(KEY_START_Y, -1f),
                        message.data.getFloat(KEY_END_X, -1f),
                        message.data.getFloat(KEY_END_Y, -1f),
                        message.data.getLong(KEY_DURATION, 400L),
                        message.data.getString(KEY_EXPECTED_PACKAGE)
                    ) == true
                }.getOrDefault(false)
            )

            CMD_SCREENSHOT -> sendScreenshot(replyTo, message, service)

            CMD_WAIT_FOREGROUND_PACKAGE -> {
                val expected = message.data.getString(KEY_EXPECTED_PACKAGE).orEmpty()
                val timeoutMs = message.data.getLong(KEY_TIMEOUT_MS, 5_000L).coerceIn(250L, 8_000L)
                scope.launch {
                    val arrived = runCatching {
                        service?.awaitForegroundPackage(expected, timeoutMs) == true
                    }.getOrDefault(false)
                    sendBoolean(replyTo, message, arrived)
                }
            }

            CMD_TASK_GLOW -> {
                val active = message.data.getBoolean(KEY_ACTIVE, false)
                val applied = runCatching {
                    service?.setTaskGlow(active)
                    service != null
                }.getOrDefault(false)
                sendBoolean(replyTo, message, applied)
            }

            else -> sendReply(replyTo, message, Bundle().apply {
                putBoolean(KEY_RESULT, false)
                putString(KEY_ERROR, "unsupported_command")
            })
        }
    }

    private fun sendBoolean(replyTo: Messenger, request: Message, result: Boolean) {
        sendReply(replyTo, request, Bundle().apply { putBoolean(KEY_RESULT, result) })
    }

    private fun sendReply(replyTo: Messenger, request: Message, data: Bundle) {
        val response = Message.obtain(null, request.what).apply {
            arg1 = request.arg1
            this.data = data
        }
        runCatching { replyTo.send(response) }.onFailure {
            GuideAccessibilityLifecycleLog.record(this, "bridge:reply_failed:" + it.javaClass.simpleName)
        }
    }

    private fun createResponsePipe(
        replyTo: Messenger,
        request: Message
    ): ParcelFileDescriptor? {
        val pipe = try {
            ParcelFileDescriptor.createPipe()
        } catch (error: IOException) {
            sendReply(replyTo, request, Bundle().apply {
                putBoolean(KEY_RESULT, false)
                putString(KEY_ERROR, "pipe_create_failed")
            })
            return null
        }

        val response = Message.obtain(null, request.what).apply {
            arg1 = request.arg1
            data = Bundle().apply {
                putBoolean(KEY_RESULT, true)
                putParcelable(KEY_PAYLOAD_FD, pipe[0])
            }
        }

        return try {
            replyTo.send(response)
            pipe[0].close()
            pipe[1]
        } catch (error: RemoteException) {
            runCatching { pipe[0].close() }
            runCatching { pipe[1].close() }
            null
        }
    }

    private fun sendUtf8Payload(replyTo: Messenger, request: Message, value: String) {
        val bytes = value.toByteArray(Charsets.UTF_8)
        if (bytes.size > 1_500_000) {
            sendReply(replyTo, request, Bundle().apply {
                putBoolean(KEY_RESULT, false)
                putString(KEY_ERROR, "snapshot_too_large")
            })
            return
        }

        val output = createResponsePipe(replyTo, request) ?: run {
            bytes.fill(0)
            return
        }
        ioExecutor.execute {
            try {
                ParcelFileDescriptor.AutoCloseOutputStream(output).use { it.write(bytes) }
            } catch (_: IOException) {
                // The main process may have cancelled the read after a timeout.
            } finally {
                bytes.fill(0)
            }
        }
    }

    private fun sendScreenshot(
        replyTo: Messenger,
        request: Message,
        service: GuideAccessibilityService?
    ) {
        if (service == null) {
            sendReply(replyTo, request, Bundle().apply {
                putBoolean(KEY_RESULT, false)
                putString(KEY_ERROR, "accessibility_service_disconnected")
            })
            return
        }

        val output = createResponsePipe(replyTo, request) ?: return
        scope.launch {
            try {
                val captured = service.withEphemeralScreenshot { bytes ->
                    withContext(Dispatchers.IO) {
                        ParcelFileDescriptor.AutoCloseOutputStream(output).use { stream ->
                            stream.write(bytes)
                            stream.flush()
                        }
                    }
                    true
                } ?: false
                if (!captured) {
                    runCatching { output.close() }
                    GuideAccessibilityLifecycleLog.record(this@AccessibilityBridgeService, "bridge:screenshot_unavailable")
                }
            } catch (error: Exception) {
                runCatching { output.close() }
                GuideAccessibilityLifecycleLog.record(
                    this@AccessibilityBridgeService,
                    "bridge:screenshot_failed:" + error.javaClass.simpleName
                )
            }
        }
    }
}
