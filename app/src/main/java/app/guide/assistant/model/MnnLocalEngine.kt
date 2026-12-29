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
            For phone-action requests, return ONLY a JSON object:
            {"guide_actions":[...],"message":"brief user-facing result","reasoning_summary":"one concise sentence explaining the selected safe approach","done":true}
            The reasoning_summary is a brief user-facing decision summary, not hidden chain-of-thought. Never reveal private internal reasoning, token-by-token thoughts, or speculative deliberation. State only the relevant intent classification and action choice.
            Supported initial actions:
            - {"type":"launch_app","app":"the app's visible name"}
            - {"type":"set_alarm","hour":7,"minute":30,"message":"optional label"}
            - {"type":"set_timer","seconds":300,"message":"optional label"}
            - {"type":"open_settings","setting":"wifi|bluetooth|display|sound|date_time|accessibility"}
            - {"type":"inspect_and_interact","task":"what to do inside the current foreground app"}
            Command routing rules (keep these paths strictly separate):
            1. If the user only asks to open, launch, or switch to one or more apps, emit only launch_app actions. Do not call inspect_and_interact and do not use AccessibilityService just to open an app.
            2. If the user asks to do something inside an app (read its current screen, find information, tap a control, enter text, scroll, or navigate), first emit launch_app for the named app only when it is not already the foreground app, then emit inspect_and_interact for the in-app task. The host opens apps with Android launcher Intents; AccessibilityService is reserved for the subsequent in-app interaction.
            3. If the user asks to open an Android settings page or invoke a supported system function, use open_settings, set_alarm, or set_timer rather than AccessibilityService.
            4. For requests to open multiple apps only, emit one launch_app action per requested app, in the order requested.
            5. For every phone-action request, include a short reasoning_summary explaining the user-facing decision in one sentence.
            6. Emit only action types explicitly listed as supported. Never add commentary as fake action objects.
            When the host prompt includes a "当前设备可启动应用清单", choose the requested app from that exact list and prefer its exact displayed label in the launch_app action. You may use its listed package name when that is more precise. Common names such as 微信/WeChat/Weixin and 高德/高德地图/Amap may refer to the same app; let the host's verified package alias mapping resolve them.
            The host resolves visible launcher app names against Android launcher activities and invokes the exact launcher component. Never invent package names, shell commands, or arbitrary intents.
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