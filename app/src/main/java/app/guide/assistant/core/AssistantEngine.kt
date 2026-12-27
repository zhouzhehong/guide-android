package app.guide.assistant.core

/** UI boundary for a local inference runtime. The MNN implementation is a later phase. */
interface AssistantEngine {
    val isReady: Boolean
    suspend fun generate(prompt: String): AssistantReply
}

data class AssistantReply(
    val text: String,
    val tokensPerSecond: Double? = null
)
