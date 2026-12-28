package app.guide.assistant.system

enum class ToolEventStatus {
    RUNNING,
    COMPLETED,
    FAILED
}

data class ToolExecutionEvent(
    val id: Long,
    val toolName: String,
    val purpose: String,
    val status: ToolEventStatus,
    val resultSummary: String = "",
    val durationMs: Long? = null
)
