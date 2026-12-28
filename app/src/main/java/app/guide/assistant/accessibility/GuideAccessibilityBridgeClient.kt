package app.guide.assistant.accessibility

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.ParcelFileDescriptor
import android.os.RemoteException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.resume
import kotlinx.coroutines.CancellableContinuation

/**
 * Main-process client for the isolated :a11y process.
 *
 * Control messages use Messenger. Potentially large snapshot and screenshot payloads use
 * ParcelFileDescriptor pipes so Binder's transaction buffer is never used for image bytes.
 */
class GuideAccessibilityBridgeClient(context: Context) : AutoCloseable {
    data class Status(val connected: Boolean, val servicePid: Int)

    private val appContext = context.applicationContext
    private val lock = Any()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val nextRequestId = AtomicInteger(1)
    private val pendingRequests = ConcurrentHashMap<Int, CancellableContinuation<Bundle?>>()

    @Volatile
    private var remoteMessenger: Messenger? = null

    private var isBound = false
    @Volatile
    private var closed = false
    private var connectionSignal = CompletableDeferred<Messenger?>()

    private val responseMessenger = Messenger(
        Handler(Looper.getMainLooper()) { response ->
            val continuation = pendingRequests.remove(response.arg1)
            if (continuation?.isActive == true) continuation.resume(response.data)
            true
        }
    )

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: android.os.IBinder?) {
            val connected = service?.let(::Messenger)
            remoteMessenger = connected
            synchronized(lock) {
                if (!connectionSignal.isCompleted) connectionSignal.complete(connected)
            }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            remoteMessenger = null
            synchronized(lock) {
                connectionSignal = CompletableDeferred()
            }
            failPendingRequests()
        }

        override fun onBindingDied(name: ComponentName?) {
            remoteMessenger = null
            val shouldUnbind = synchronized(lock) {
                val wasBound = isBound
                isBound = false
                if (!connectionSignal.isCompleted) connectionSignal.complete(null)
                wasBound
            }
            if (shouldUnbind) runCatching { appContext.unbindService(this) }
            failPendingRequests()
            if (!closed) mainHandler.postDelayed({ bind() }, 500L)
        }

        override fun onNullBinding(name: ComponentName?) {
            remoteMessenger = null
            val shouldUnbind = synchronized(lock) {
                val wasBound = isBound
                isBound = false
                if (!connectionSignal.isCompleted) connectionSignal.complete(null)
                wasBound
            }
            if (shouldUnbind) runCatching { appContext.unbindService(this) }
            failPendingRequests()
        }
    }

    /** Start one persistent binding while the main application process is alive. */
    fun bind() {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post { bind() }
            return
        }

        synchronized(lock) {
            if (closed || isBound || remoteMessenger != null) return
            isBound = true
            connectionSignal = CompletableDeferred()
        }

        val accepted = runCatching {
            appContext.bindService(
                Intent(appContext, AccessibilityBridgeService::class.java),
                serviceConnection,
                Context.BIND_AUTO_CREATE
            )
        }.getOrDefault(false)

        if (!accepted) {
            synchronized(lock) {
                isBound = false
                remoteMessenger = null
                if (!connectionSignal.isCompleted) connectionSignal.complete(null)
            }
        }
    }

    private suspend fun awaitMessenger(): Messenger? {
        remoteMessenger?.let { return it }
        withContext(Dispatchers.Main.immediate) { bind() }
        val signal = synchronized(lock) { connectionSignal }
        return withTimeoutOrNull(5_000L) { signal.await() } ?: remoteMessenger
    }

    private suspend fun request(
        command: Int,
        data: Bundle = Bundle(),
        timeoutMs: Long = 8_000L
    ): Bundle? {
        val remote = awaitMessenger() ?: return null
        return withTimeoutOrNull(timeoutMs) {
            suspendCancellableCoroutine { continuation ->
                val id = nextRequestId.getAndUpdate { if (it == Int.MAX_VALUE) 1 else it + 1 }
                pendingRequests[id] = continuation
                continuation.invokeOnCancellation { pendingRequests.remove(id, continuation) }

                val message = Message.obtain(null, command).apply {
                    arg1 = id
                    this.data = data
                    replyTo = responseMessenger
                }
                try {
                    remote.send(message)
                } catch (_: RemoteException) {
                    pendingRequests.remove(id)
                    if (continuation.isActive) continuation.resume(null)
                }
            }
        }
    }

    suspend fun getStatus(): Status? {
        val data = request(AccessibilityBridgeService.CMD_STATUS) ?: return null
        return Status(
            connected = data.getBoolean(AccessibilityBridgeService.KEY_CONNECTED),
            servicePid = data.getInt(AccessibilityBridgeService.KEY_SERVICE_PID, -1)
        )
    }

    suspend fun isServiceConnected(): Boolean = getStatus()?.connected == true

    suspend fun readActiveWindowSnapshot(): String? {
        val response = request(AccessibilityBridgeService.CMD_READ_SNAPSHOT) ?: return null
        if (!response.getBoolean(AccessibilityBridgeService.KEY_RESULT)) return null
        val descriptor = response.getParcelable(
            AccessibilityBridgeService.KEY_PAYLOAD_FD,
            ParcelFileDescriptor::class.java
        ) ?: return null
        val bytes = readPipe(descriptor, 1_500_000) ?: return null
        return try {
            String(bytes, Charsets.UTF_8)
        } finally {
            bytes.fill(0)
        }
    }

    suspend fun performNodeAction(path: String, action: String, text: String? = null): Boolean {
        val data = Bundle().apply {
            putString(AccessibilityBridgeService.KEY_PATH, path)
            putString(AccessibilityBridgeService.KEY_ACTION, action)
            putString(AccessibilityBridgeService.KEY_TEXT, text)
        }
        return request(AccessibilityBridgeService.CMD_NODE_ACTION, data)
            ?.getBoolean(AccessibilityBridgeService.KEY_RESULT) == true
    }

    suspend fun performGlobalBack(): Boolean =
        request(AccessibilityBridgeService.CMD_GLOBAL_BACK)
            ?.getBoolean(AccessibilityBridgeService.KEY_RESULT) == true

    suspend fun performTap(x: Float, y: Float): Boolean {
        val data = Bundle().apply {
            putFloat(AccessibilityBridgeService.KEY_X, x)
            putFloat(AccessibilityBridgeService.KEY_Y, y)
        }
        return request(AccessibilityBridgeService.CMD_TAP, data)
            ?.getBoolean(AccessibilityBridgeService.KEY_RESULT) == true
    }

    suspend fun performSwipe(
        startX: Float,
        startY: Float,
        endX: Float,
        endY: Float,
        durationMs: Long
    ): Boolean {
        val data = Bundle().apply {
            putFloat(AccessibilityBridgeService.KEY_START_X, startX)
            putFloat(AccessibilityBridgeService.KEY_START_Y, startY)
            putFloat(AccessibilityBridgeService.KEY_END_X, endX)
            putFloat(AccessibilityBridgeService.KEY_END_Y, endY)
            putLong(AccessibilityBridgeService.KEY_DURATION, durationMs)
        }
        return request(AccessibilityBridgeService.CMD_SWIPE, data)
            ?.getBoolean(AccessibilityBridgeService.KEY_RESULT) == true
    }

    suspend fun <T> withEphemeralScreenshot(consumer: suspend (ByteArray) -> T): T? {
        val response = request(
            AccessibilityBridgeService.CMD_SCREENSHOT,
            timeoutMs = 5_000L
        ) ?: return null
        if (!response.getBoolean(AccessibilityBridgeService.KEY_RESULT)) return null
        val descriptor = response.getParcelable(
            AccessibilityBridgeService.KEY_PAYLOAD_FD,
            ParcelFileDescriptor::class.java
        ) ?: return null
        val bytes = withTimeoutOrNull(15_000L) { readPipe(descriptor, 16 * 1024 * 1024) }
            ?: run {
                runCatching { descriptor.close() }
                return null
            }
        if (bytes.isEmpty()) {
            bytes.fill(0)
            return null
        }
        return try {
            consumer(bytes)
        } finally {
            bytes.fill(0)
        }
    }

    private suspend fun readPipe(
        descriptor: ParcelFileDescriptor,
        maxBytes: Int
    ): ByteArray? = withTimeoutOrNull(15_000L) {
        withContext(Dispatchers.IO) {
            try {
                ParcelFileDescriptor.AutoCloseInputStream(descriptor).use { input ->
                    val output = WipingPipeOutputStream()
                    try {
                        val buffer = ByteArray(8 * 1024)
                        var total = 0
                        while (true) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            total += count
                            if (total > maxBytes) throw IOException("Accessibility payload exceeds its size limit.")
                            output.write(buffer, 0, count)
                        }
                        output.copyAndWipe()
                    } finally {
                        output.close()
                    }
                }
            } catch (_: Exception) {
                runCatching { descriptor.close() }
                null
            }
        }
    } ?: run {
        runCatching { descriptor.close() }
        null
    }

    private fun failPendingRequests() {
        pendingRequests.entries.forEach { (id, continuation) ->
            if (pendingRequests.remove(id, continuation) && continuation.isActive) {
                continuation.resume(null)
            }
        }
    }

    override fun close() {
        val unbind = synchronized(lock) {
            closed = true
            val wasBound = isBound
            isBound = false
            remoteMessenger = null
            if (!connectionSignal.isCompleted) connectionSignal.complete(null)
            wasBound
        }
        if (unbind) {
            if (Looper.myLooper() == Looper.getMainLooper()) {
                runCatching { appContext.unbindService(serviceConnection) }
            } else {
                mainHandler.post { runCatching { appContext.unbindService(serviceConnection) } }
            }
        }
        failPendingRequests()
    }
}


private class WipingPipeOutputStream : ByteArrayOutputStream(16 * 1024) {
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
