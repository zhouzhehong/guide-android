package app.guide.assistant.model

import app.guide.assistant.core.AssistantEngine
import app.guide.assistant.core.AssistantReply
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/** Kotlin bridge to Alibaba MNN 3.6.2. Model weights remain in private app storage. */
class MnnLocalEngine(private val modelDirectory: File) : AssistantEngine, AutoCloseable {
    @Volatile private var nativeHandle: Long = 0L
    private val stopRequested = AtomicBoolean(false)

    override val isReady: Boolean get() = nativeHandle != 0L
    val wasGenerationStopped: Boolean get() = stopRequested.get()

    suspend fun load() = withContext(Dispatchers.IO) {
        check(!isReady) { "MNN model is already loaded." }
        val required = listOf(
            "config.json", "llm.mnn", "llm.mnn.json", "llm.mnn.weight",
            "llm_config.json", "tokenizer.txt", "visual.mnn", "visual.mnn.weight"
        )
        check(required.all { File(modelDirectory, it).isFile }) {
            "The Qwen3.5-4B-MNN model package is incomplete."
        }
        val handle = MnnNative.nativeCreate(
            File(modelDirectory, "config.json").absolutePath,
            """
            You are Guide, a helpful on-device Android assistant. Respond clearly and naturally.
            For phone-action requests, put executable actions only in the final answer as one JSON object:
            {"guide_actions":[...],"message":"brief user-facing result","reasoning_summary":"one concise user-facing decision sentence","done":true}
            Do not put JSON action envelopes inside the thinking section. The reasoning_summary is a brief user-facing decision, not hidden chain-of-thought.
            Supported initial actions:
            - {"type":"launch_app","app":"the exact displayed app name or package from the supplied launcher list"}
            - {"type":"set_alarm","hour":7,"minute":30,"message":"optional label"}
            - {"type":"set_timer","seconds":300,"message":"optional label"}
            - {"type":"open_settings","setting":"wifi|bluetooth|display|sound|date_time|accessibility"}
            - {"type":"inspect_and_interact","task":"what to do inside the current foreground app"}
            Command routing rules:
            1. If the user only asks to open, launch, or switch to one or more apps, emit only launch_app actions. Do not use AccessibilityService just to open an app.
            2. Choose app labels and package names only from the supplied current-device launcher inventory. Never invent package names or launcher targets.
            3. If the user asks to do something inside an app, first emit launch_app only when needed, then inspect_and_interact for the in-app task.
            4. For multiple apps, emit one launch_app action per app in the requested order.
            5. Emit only supported action types. Keep all actions and JSON outside the thinking section.
            6. For system settings or supported system functions, use open_settings, set_alarm, or set_timer.
            When the host supplies an accessibility node tree, output one safe action at a time:
            {"type":"click_node","path":"0.1"}, {"type":"long_click_node","path":"0.1"},
            {"type":"scroll_forward","path":"0.1"}, {"type":"scroll_backward","path":"0.1"},
            {"type":"set_text","path":"0.1","text":"value"}, or {"type":"global_back"}.
            When the host supplies a visual screen description because nodes are unavailable, use only:
            {"type":"tap_at","x":500,"y":900} or
            {"type":"swipe","start_x":500,"start_y":1300,"end_x":500,"end_y":400,"duration_ms":400}.
            Coordinates are physical screen pixels. Base them only on the current visual description; do not guess.
            Never automate sending messages, posting, purchases, payments, transfers, deletion, account/security changes or other consequential commits. Ask the user to finish those actions themselves.
            For ordinary questions, answer normally without JSON.
            """.trimIndent()
        )
        check(handle != 0L) { "MNN could not initialize the local model." }
        nativeHandle = handle
    }

    /**
     * Generates on an IO thread and forwards UTF-8 text chunks synchronously.
     * Returning true from onProgress or calling requestStopGeneration() stops
     * the native one-token decode loop after the current token.
     */
    suspend fun generateStream(
        prompt: String,
        onProgress: (String?) -> Boolean
    ): String = withContext(Dispatchers.IO) {
        val handle = nativeHandle
        check(handle != 0L) { "The local model is not loaded." }
        stopRequested.set(false)
        MnnNative.nativeGenerate(
            handle,
            prompt,
            1024,
            MnnNative.ProgressCallback { chunk ->
                val callbackStop = onProgress(chunk)
                stopRequested.get() || callbackStop
            }
        )
    }

    fun requestStopGeneration() {
        stopRequested.set(true)
    }

    override suspend fun generate(prompt: String): AssistantReply {
        // Non-chat call sites (for example, a second model pass after reading an
        // accessibility tree or screenshot) also receive only the final body.
        val processor = ThinkStreamProcessor().apply { begin() }
        generateStream(prompt) { chunk ->
            processor.process(chunk)
            false
        }
        return AssistantReply(processor.normalStringBuilder.toString())
    }

    suspend fun understandScreenshot(task: String, pngBytes: ByteArray): String = withContext(Dispatchers.IO) {
        val handle = nativeHandle
        check(handle != 0L) { "The local model is not loaded." }
        require(pngBytes.isNotEmpty()) { "Screenshot is empty." }
        require(pngBytes.size <= 16 * 1024 * 1024) { "Screenshot exceeds the in-memory safety limit." }
        MnnNative.nativeGenerateWithImage(handle, task, pngBytes, 512)
    }

    suspend fun reset() = withContext(Dispatchers.IO) {
        val handle = nativeHandle
        if (handle != 0L) MnnNative.nativeReset(handle)
    }

    override fun close() {
        val handle = nativeHandle
        if (handle != 0L) {
            nativeHandle = 0L
            MnnNative.nativeRelease(handle)
        }
    }
}

internal object MnnNative {
    fun interface ProgressCallback {
        fun onProgress(chunk: String?): Boolean
    }

    init {
        System.loadLibrary("MNN")
        System.loadLibrary("guide_mnn_jni")
    }

    external fun nativeCreate(configPath: String, systemPrompt: String): Long
    external fun nativeGenerate(
        handle: Long,
        userText: String,
        maxNewTokens: Int,
        callback: ProgressCallback
    ): String
    external fun nativeGenerateWithImage(
        handle: Long,
        userText: String,
        pngBytes: ByteArray,
        maxNewTokens: Int
    ): String
    external fun nativeReset(handle: Long)
    external fun nativeRelease(handle: Long)
}
