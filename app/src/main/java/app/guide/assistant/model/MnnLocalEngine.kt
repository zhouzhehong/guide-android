package app.guide.assistant.model

import app.guide.assistant.core.AssistantEngine
import app.guide.assistant.core.AssistantReply
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** Kotlin bridge to Alibaba MNN 3.6.2. Model weights remain in private app storage. */
class MnnLocalEngine(private val modelDirectory: File) : AssistantEngine, AutoCloseable {
    @Volatile private var nativeHandle: Long = 0L
    override val isReady: Boolean get() = nativeHandle != 0L

    suspend fun load() = withContext(Dispatchers.IO) {
        check(!isReady) { "MNN model is already loaded." }
        val required = listOf(
            "config.json", "llm.mnn", "llm.mnn.json", "llm.mnn.weight",
            "llm_config.json", "tokenizer.txt", "visual.mnn", "visual.mnn.weight"
        )
        check(required.all { File(modelDirectory, it).isFile }) { "The Qwen3.5-4B-MNN model package is incomplete." }
        val handle = MnnNative.nativeCreate(
            File(modelDirectory, "config.json").absolutePath,
            """
            You are Guide, a helpful on-device Android assistant. Respond clearly and naturally.
            You may request host actions by returning ONLY a JSON object:
            {"guide_actions":[...],"message":"brief status","done":true}
            Supported initial actions:
            - {"type":"launch_app","app":"the app's visible name"}
            - {"type":"set_alarm","hour":7,"minute":30,"message":"optional label"}
            - {"type":"set_timer","seconds":300,"message":"optional label"}
            - {"type":"open_settings","setting":"wifi|bluetooth|display|sound|date_time|accessibility"}
            - {"type":"inspect_and_interact","task":"what to do inside the current foreground app"}
            For app-only requests, emit one launch_app action per app requested.
            For tasks inside apps, launch the app first when needed, then use inspect_and_interact.
            The host invokes Android APIs and system intents. Never invent package names, shell commands, or arbitrary intents.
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

    override suspend fun generate(prompt: String): AssistantReply = withContext(Dispatchers.IO) {
        val handle = nativeHandle
        check(handle != 0L) { "The local model is not loaded." }
        AssistantReply(MnnNative.nativeGenerate(handle, prompt, 1024))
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
        if (handle != 0L) { nativeHandle = 0L; MnnNative.nativeRelease(handle) }
    }
}

internal object MnnNative {
    init {
        System.loadLibrary("MNN")
        System.loadLibrary("guide_mnn_jni")
    }
    external fun nativeCreate(configPath: String, systemPrompt: String): Long
    external fun nativeGenerate(handle: Long, userText: String, maxNewTokens: Int): String
    external fun nativeGenerateWithImage(handle: Long, userText: String, pngBytes: ByteArray, maxNewTokens: Int): String
    external fun nativeReset(handle: Long)
    external fun nativeRelease(handle: Long)
}