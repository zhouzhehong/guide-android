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
        val required = listOf("config.json", "llm.mnn", "llm.mnn.json", "llm.mnn.weight", "llm_config.json", "tokenizer.txt")
        check(required.all { File(modelDirectory, it).isFile }) { "The Qwen3.5-4B-MNN model package is incomplete." }
        val handle = MnnNative.nativeCreate(
            File(modelDirectory, "config.json").absolutePath,
            "You are Guide, a helpful personal assistant. Respond clearly, accurately and naturally."
        )
        check(handle != 0L) { "MNN could not initialize the local model." }
        nativeHandle = handle
    }

    override suspend fun generate(prompt: String): AssistantReply = withContext(Dispatchers.IO) {
        val handle = nativeHandle
        check(handle != 0L) { "The local model is not loaded." }
        AssistantReply(MnnNative.nativeGenerate(handle, prompt, 1024))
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
    external fun nativeReset(handle: Long)
    external fun nativeRelease(handle: Long)
}