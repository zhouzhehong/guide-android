package app.guide.assistant.accessibility

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Bundle
import android.os.IBinder
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.ParcelFileDescriptor
import android.os.RemoteException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CancellationException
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
    private companion object {
        // Binding can involve cold-starting :a11y. Keep the original Android lifecycle budget.
        const val BIND_TIMEOUT_MS = 5_000L
        // A client timeout stops waiting; it does not revoke a Message already accepted remotely.
        // Preserve enough time for system-mediated actions on a busy device.
        const val CONTROL_REQUEST_TIMEOUT_MS = 8_000L
        const val SNAPSHOT_REQUEST_TIMEOUT_MS = 8_000L
    }

    data class Status(
        val connected: Boolean,
        val servicePid: Int,
        val readableNodeCount: Int,
        val activePackage: String,
        val gesturesAvailable: Boolean
    )

    private val appContext = context.applicationContext
    private val lock = Any()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val nextRequestId = AtomicInteger(1)
    private val pendingRequests = ConcurrentHashMap<Int, CancellableContinuation<Bundle?>>()

    @Volatile
    private var remoteMessenger: Messenger? = null

    @Volatile
    private var remoteBinder: IBinder? = null

    private var remoteDeathRecipient: IBinder.DeathRecipient? = null

    private fun handleRemoteBinderDeath(deathRecipient: IBinder.DeathRecipient) {
        val previousSignal = synchronized(lock) {
            if (remoteDeathRecipient !== deathRecipient) {
                null
            } else {
                remoteMessenger = null
                remoteBinder = null
                remoteDeathRecipient = null
                val previous = connectionSignal
                connectionSignal = CompletableDeferred()
                previous
            }
        }
        if (previousSignal != null) {
            previousSignal.complete(null)
            GuideAccessibilityLifecycleLog.record(appContext, "main:bridge:binder_died")
            failPendingRequests()
        }
    }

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
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            if (service == null) {
                val previousSignal = synchronized(lock) {
                    if (closed || !isBound) return
                    isBound = false
                    remoteBinder = null
                    remoteDeathRecipient = null
                    remoteMessenger = null
                    val previous = connectionSignal
                    connectionSignal = CompletableDeferred()
                    previous
                }
                previousSignal.complete(null)
                runCatching { appContext.unbindService(this) }
                GuideAccessibilityLifecycleLog.record(appContext, "main:bridge:connected_with_null_binder")
                failPendingRequests()
                return
            }

            var rejectedBinding = false
            var rejectedSignal: CompletableDeferred<Messenger?>? = null
            synchronized(lock) {
                if (closed || !isBound) return
                val deathRecipient = object : IBinder.DeathRecipient {
                    override fun binderDied() {
                        handleRemoteBinderDeath(this)
                    }

                    override fun binderDied(who: IBinder) {
                        handleRemoteBinderDeath(this)
                    }
                }
                try {
                    service.linkToDeath(deathRecipient, 0)
                    remoteBinder = service
                    remoteDeathRecipient = deathRecipient
                    val connected = Messenger(service)
                    remoteMessenger = connected
                    if (!connectionSignal.isCompleted) connectionSignal.complete(connected)
                } catch (error: RemoteException) {
                    rejectedBinding = true
                    isBound = false
                    remoteBinder = null
                    remoteDeathRecipient = null
                    remoteMessenger = null
                    rejectedSignal = connectionSignal
                    connectionSignal = CompletableDeferred()
                    GuideAccessibilityLifecycleLog.record(
                        appContext,
                        "main:bridge:link_to_death_failed:" + error.javaClass.simpleName
                    )
                }
            }
            if (rejectedBinding) {
                rejectedSignal?.complete(null)
                runCatching { appContext.unbindService(this) }
                failPendingRequests()
                return
            }
            GuideAccessibilityLifecycleLog.record(
                appContext,
                "main:bridge:service_connected binder_alive=${service.isBinderAlive}"
            )
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            val (previousBinder, previousRecipient, previousSignal) = synchronized(lock) {
                val binder = remoteBinder
                val recipient = remoteDeathRecipient
                remoteBinder = null
                remoteDeathRecipient = null
                remoteMessenger = null
                val signal = connectionSignal
                connectionSignal = CompletableDeferred()
                Triple(binder, recipient, signal)
            }
            if (previousBinder != null && previousRecipient != null) {
                runCatching { previousBinder.unlinkToDeath(previousRecipient, 0) }
            }
            previousSignal.complete(null)
            GuideAccessibilityLifecycleLog.record(appContext, "main:bridge:service_disconnected")
            failPendingRequests()
        }

        override fun onBindingDied(name: ComponentName?) {
            val (previousBinder, previousRecipient, shouldUnbind) = synchronized(lock) {
                val binder = remoteBinder
                val recipient = remoteDeathRecipient
                remoteBinder = null
                remoteDeathRecipient = null
                remoteMessenger = null
                val wasBound = isBound
                isBound = false
                if (!connectionSignal.isCompleted) connectionSignal.complete(null)
                Triple(binder, recipient, wasBound)
            }
            if (previousBinder != null && previousRecipient != null) {
                runCatching { previousBinder.unlinkToDeath(previousRecipient, 0) }
            }
            GuideAccessibilityLifecycleLog.record(appContext, "main:bridge:binding_died")
            if (shouldUnbind) runCatching { appContext.unbindService(this) }
            failPendingRequests()
            if (shouldUnbind && !closed && GuideAccessibilityService.isEnabled(appContext)) {
                mainHandler.postDelayed({
                    if (!closed && GuideAccessibilityService.isEnabled(appContext)) bind()
                }, 500L)
            }
        }

        override fun onNullBinding(name: ComponentName?) {
            val (previousBinder, previousRecipient, shouldUnbind) = synchronized(lock) {
                val binder = remoteBinder
                val recipient = remoteDeathRecipient
                remoteBinder = null
                remoteDeathRecipient = null
                remoteMessenger = null
                val wasBound = isBound
                isBound = false
                if (!connectionSignal.isCompleted) connectionSignal.complete(null)
                Triple(binder, recipient, wasBound)
            }
            if (previousBinder != null && previousRecipient != null) {
                runCatching { previousBinder.unlinkToDeath(previousRecipient, 0) }
            }
            GuideAccessibilityLifecycleLog.record(appContext, "main:bridge:null_binding")
            if (shouldUnbind) runCatching { appContext.unbindService(this) }
            failPendingRequests()
        }
    }

    /**
     * Release the current binding without permanently disabling this client.
     * MainActivity uses this when accessibility is off; the same Activity can bind again
     * after the user returns from Android Settings and enables the service.
     */
    fun unbind() {
        releaseBinding(permanently = false)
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

        val bindResult = runCatching {
            appContext.bindService(
                Intent(appContext, AccessibilityBridgeService::class.java),
                serviceConnection,
                Context.BIND_AUTO_CREATE
            )
        }
        val accepted = bindResult.getOrDefault(false)
        GuideAccessibilityLifecycleLog.record(
            appContext,
            if (accepted) "main:bridge:bind_requested"
            else "main:bridge:bind_rejected:" +
                (bindResult.exceptionOrNull()?.javaClass?.simpleName ?: "not_accepted")
        )

        if (!accepted) {
            synchronized(lock) {
                isBound = false
                remoteBinder = null
                remoteMessenger = null
                if (!connectionSignal.isCompleted) connectionSignal.complete(null)
            }
        }
    }

    private suspend fun awaitMessenger(): Messenger? {
        remoteMessenger?.let { return it }
        withContext(Dispatchers.Main.immediate) { bind() }
        val signal = synchronized(lock) { connectionSignal }
        val connected = withTimeoutOrNull(BIND_TIMEOUT_MS) { signal.await() }
        if (connected != null) return connected
        if (signal.isCompleted) return remoteMessenger

        return withContext(Dispatchers.Main.immediate) {
            val expiredBinding = synchronized(lock) {
                if (connectionSignal !== signal || remoteMessenger != null) {
                    null
                } else {
                    val binder = remoteBinder
                    val recipient = remoteDeathRecipient
                    val wasBound = isBound
                    isBound = false
                    remoteBinder = null
                    remoteDeathRecipient = null
                    remoteMessenger = null
                    val previousSignal = connectionSignal
                    connectionSignal = CompletableDeferred()
                    Triple(wasBound, binder, recipient) to previousSignal
                }
            }

            if (expiredBinding != null) {
                val (binding, previousSignal) = expiredBinding
                val (shouldUnbind, binder, recipient) = binding
                previousSignal.complete(null)
                if (binder != null && recipient != null) {
                    runCatching { binder.unlinkToDeath(recipient, 0) }
                }
                if (shouldUnbind) {
                    runCatching { appContext.unbindService(serviceConnection) }
                }
                GuideAccessibilityLifecycleLog.record(
                    appContext,
                    "main:bridge:bind_timeout_ms=${BIND_TIMEOUT_MS} binding_released=true"
                )
            }
            remoteMessenger
        }
    }

    private suspend fun request(
        command: Int,
        data: Bundle = Bundle(),
        timeoutMs: Long = CONTROL_REQUEST_TIMEOUT_MS
    ): Bundle? {
        val remote = awaitMessenger() ?: return null
        var sendFailed = false
        val result = withTimeoutOrNull(timeoutMs) {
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
                } catch (error: RemoteException) {
                    sendFailed = true
                    pendingRequests.remove(id)
                    GuideAccessibilityLifecycleLog.record(
                        appContext,
                        "main:bridge:send_failed command=$command request_id=$id error=${error.javaClass.simpleName}"
                    )
                    if (continuation.isActive) continuation.resume(null)
                }
            }
        }
        if (result == null && !sendFailed) {
            GuideAccessibilityLifecycleLog.record(
                appContext,
                "main:bridge:request_timeout command=$command timeout_ms=$timeoutMs"
            )
        }
        return result
    }

    suspend fun getStatus(): Status? {
        val data = request(AccessibilityBridgeService.CMD_STATUS) ?: return null
        return Status(
            connected = data.getBoolean(AccessibilityBridgeService.KEY_CONNECTED),
            servicePid = data.getInt(AccessibilityBridgeService.KEY_SERVICE_PID, -1),
            readableNodeCount = data.getInt(AccessibilityBridgeService.KEY_READABLE_NODE_COUNT, 0),
            activePackage = data.getString(AccessibilityBridgeService.KEY_ACTIVE_PACKAGE).orEmpty(),
            gesturesAvailable = data.getBoolean(AccessibilityBridgeService.KEY_GESTURES_AVAILABLE)
        )
    }

    suspend fun isServiceConnected(): Boolean = getStatus()?.connected == true

    suspend fun awaitForegroundPackage(expectedPackage: String, timeoutMs: Long = 5_000L): Boolean {
        val data = Bundle().apply {
            putString(AccessibilityBridgeService.KEY_EXPECTED_PACKAGE, expectedPackage)
            putLong(AccessibilityBridgeService.KEY_TIMEOUT_MS, timeoutMs)
        }
        return request(
            AccessibilityBridgeService.CMD_WAIT_FOREGROUND_PACKAGE,
            data,
            timeoutMs = timeoutMs + 1_500L
        )?.getBoolean(AccessibilityBridgeService.KEY_RESULT) == true
    }

    suspend fun setTaskGlow(active: Boolean): Boolean {
        val data = Bundle().apply {
            putBoolean(AccessibilityBridgeService.KEY_ACTIVE, active)
        }
        return request(AccessibilityBridgeService.CMD_TASK_GLOW, data)
            ?.getBoolean(AccessibilityBridgeService.KEY_RESULT) == true
    }

    suspend fun readActiveWindowSnapshot(): String? {
        val response = request(
            AccessibilityBridgeService.CMD_READ_SNAPSHOT,
            timeoutMs = SNAPSHOT_REQUEST_TIMEOUT_MS
        ) ?: return null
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

    suspend fun performNodeAction(
        path: String,
        action: String,
        text: String? = null,
        expectedPackage: String? = null
    ): Boolean {
        val data = Bundle().apply {
            putString(AccessibilityBridgeService.KEY_PATH, path)
            putString(AccessibilityBridgeService.KEY_ACTION, action)
            putString(AccessibilityBridgeService.KEY_TEXT, text)
            putString(AccessibilityBridgeService.KEY_EXPECTED_PACKAGE, expectedPackage)
        }
        return request(AccessibilityBridgeService.CMD_NODE_ACTION, data)
            ?.getBoolean(AccessibilityBridgeService.KEY_RESULT) == true
    }

    suspend fun performGlobalBack(): Boolean =
        request(AccessibilityBridgeService.CMD_GLOBAL_BACK)
            ?.getBoolean(AccessibilityBridgeService.KEY_RESULT) == true

    suspend fun performTap(x: Float, y: Float, expectedPackage: String? = null): Boolean {
        val data = Bundle().apply {
            putFloat(AccessibilityBridgeService.KEY_X, x)
            putFloat(AccessibilityBridgeService.KEY_Y, y)
            putString(AccessibilityBridgeService.KEY_EXPECTED_PACKAGE, expectedPackage)
        }
        return request(AccessibilityBridgeService.CMD_TAP, data)
            ?.getBoolean(AccessibilityBridgeService.KEY_RESULT) == true
    }

    suspend fun performSwipe(
        startX: Float,
        startY: Float,
        endX: Float,
        endY: Float,
        durationMs: Long,
        expectedPackage: String? = null
    ): Boolean {
        val data = Bundle().apply {
            putFloat(AccessibilityBridgeService.KEY_START_X, startX)
            putFloat(AccessibilityBridgeService.KEY_START_Y, startY)
            putFloat(AccessibilityBridgeService.KEY_END_X, endX)
            putFloat(AccessibilityBridgeService.KEY_END_Y, endY)
            putLong(AccessibilityBridgeService.KEY_DURATION, durationMs)
            putString(AccessibilityBridgeService.KEY_EXPECTED_PACKAGE, expectedPackage)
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
                        var totalBytes = 0L
                        try {
                            while (true) {
                                val count = input.read(buffer)
                                if (count < 0) break
                                totalBytes += count.toLong()
                                if (totalBytes > maxBytes.toLong()) {
                                    throw IOException("Accessibility payload exceeds its size limit.")
                                }
                                output.write(buffer, 0, count)
                            }
                            output.copyAndWipe()
                        } finally {
                            buffer.fill(0)
                        }
                    } finally {
                        output.close()
                    }
                }
            } catch (cancelled: CancellationException) {
                runCatching { descriptor.close() }
                throw cancelled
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
        releaseBinding(permanently = true)
    }

    private fun releaseBinding(permanently: Boolean) {
        val (shouldUnbind, previousBinder, previousRecipient) = synchronized(lock) {
            if (permanently) closed = true
            val wasBound = isBound
            isBound = false
            remoteMessenger = null
            val binder = remoteBinder
            val recipient = remoteDeathRecipient
            remoteBinder = null
            remoteDeathRecipient = null
            if (!connectionSignal.isCompleted) connectionSignal.complete(null)
            connectionSignal = CompletableDeferred()
            Triple(wasBound, binder, recipient)
        }

        if (previousBinder != null && previousRecipient != null) {
            runCatching { previousBinder.unlinkToDeath(previousRecipient, 0) }
        }
        if (shouldUnbind) {
            val unbind = { runCatching { appContext.unbindService(serviceConnection) } }
            if (Looper.myLooper() == Looper.getMainLooper()) unbind()
            else mainHandler.post { unbind() }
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
