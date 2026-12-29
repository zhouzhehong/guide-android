package app.guide.assistant.chat

import android.content.Context
import android.os.Handler
import android.os.Looper
import app.guide.assistant.system.ToolEventStatus
import app.guide.assistant.system.ToolExecutionEvent
import app.guide.assistant.ui.ConversationMessage
import app.guide.assistant.ui.ConversationProcessStatus
import app.guide.assistant.ui.ThoughtTimelineItem
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.Executors

data class ChatSession(
    val id: String,
    val title: String,
    val updatedAt: Long,
    val messages: List<ConversationMessage>
)

/**
 * Small bounded local chat history. Writes are debounced off the UI thread so token streaming
 * never serializes the complete history for every chunk. Nothing leaves the device.
 */
class ChatHistoryStore(context: Context) {
    private companion object {
        const val PREFS = "guide_chat_history"
        const val KEY_SESSIONS = "sessions_v1"
        const val MAX_SESSIONS = 40
        const val MAX_MESSAGES_PER_SESSION = 100
        const val MAX_MESSAGE_CHARS = 30_000
        const val MAX_THOUGHT_CHARS = 24_000
        const val MAX_TOOL_EVENTS = 16
    }

    private val preferences = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val writer = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "guide-chat-history").apply { isDaemon = true }
    }

    @Volatile private var pendingSnapshot: List<ChatSession>? = null
    private val saveRunnable = Runnable {
        val snapshot = pendingSnapshot ?: return@Runnable
        writer.execute { persist(snapshot) }
    }

    fun load(): List<ChatSession> {
        val raw = preferences.getString(KEY_SESSIONS, null) ?: return emptyList()
        return runCatching {
            val array = JSONArray(raw)
            buildList {
                for (index in 0 until minOf(array.length(), MAX_SESSIONS)) {
                    val item = array.optJSONObject(index) ?: continue
                    val id = item.optString("id").takeIf(String::isNotBlank) ?: continue
                    val messagesJson = item.optJSONArray("messages") ?: JSONArray()
                    val messages = ArrayList<ConversationMessage>()
                    for (messageIndex in 0 until minOf(messagesJson.length(), MAX_MESSAGES_PER_SESSION)) {
                        messagesJson.optJSONObject(messageIndex)?.let { decodeMessage(it) }?.let(messages::add)
                    }
                    if (messages.isNotEmpty()) {
                        add(
                            ChatSession(
                                id = id,
                                title = item.optString("title").ifBlank { messages.firstOrNull { it.fromUser }?.text?.take(32) ?: "新对话" },
                                updatedAt = item.optLong("updatedAt", 0L),
                                messages = messages
                            )
                        )
                    }
                }
            }.sortedByDescending(ChatSession::updatedAt)
        }.getOrDefault(emptyList())
    }

    fun saveDebounced(sessions: List<ChatSession>) {
        pendingSnapshot = sessions
            .filter { it.messages.isNotEmpty() }
            .sortedByDescending(ChatSession::updatedAt)
            .take(MAX_SESSIONS)
            .map { it.copy(messages = it.messages.takeLast(MAX_MESSAGES_PER_SESSION)) }
        mainHandler.removeCallbacks(saveRunnable)
        mainHandler.postDelayed(saveRunnable, 450L)
    }

    fun flush() {
        mainHandler.removeCallbacks(saveRunnable)
        val snapshot = pendingSnapshot ?: return
        writer.execute { persist(snapshot) }
        pendingSnapshot = null
    }

    private fun persist(sessions: List<ChatSession>) {
        runCatching {
            val array = JSONArray()
            sessions.forEach { session ->
                val messages = JSONArray()
                session.messages.takeLast(MAX_MESSAGES_PER_SESSION).forEach { messages.put(encodeMessage(it)) }
                array.put(
                    JSONObject()
                        .put("id", session.id)
                        .put("title", session.title.take(80))
                        .put("updatedAt", session.updatedAt)
                        .put("messages", messages)
                )
            }
            preferences.edit().putString(KEY_SESSIONS, array.toString()).commit()
        }
    }

    private fun encodeMessage(message: ConversationMessage): JSONObject {
        val events = JSONArray()
        message.toolEvents.takeLast(MAX_TOOL_EVENTS).forEach { event ->
            events.put(
                JSONObject()
                    .put("id", event.id)
                    .put("toolName", event.toolName.take(120))
                    .put("purpose", event.purpose.take(500))
                    .put("status", event.status.name)
                    .put("resultSummary", event.resultSummary.take(500))
                    .put("durationMs", event.durationMs ?: JSONObject.NULL)
            )
        }
        return JSONObject()
            .put("id", message.id)
            .put("fromUser", message.fromUser)
            .put("text", message.text.take(MAX_MESSAGE_CHARS))
            .put("processStatus", message.processStatus?.name ?: JSONObject.NULL)
            .put("processSummary", message.processSummary.take(500))
            .put("decisionSummary", message.decisionSummary.take(500))
            .put("toolEvents", events)
            .put("thinkingText", message.thinkingText.take(MAX_THOUGHT_CHARS))
            .put("showThinking", message.showThinking)
            .put("thinkingFinishedTime", message.thinkingFinishedTime)
    }

    private fun decodeMessage(value: JSONObject): ConversationMessage? = runCatching {
        val eventsJson = value.optJSONArray("toolEvents") ?: JSONArray()
        val events = buildList {
            for (index in 0 until minOf(eventsJson.length(), MAX_TOOL_EVENTS)) {
                val event = eventsJson.optJSONObject(index) ?: continue
                val status = runCatching {
                    ToolEventStatus.valueOf(event.optString("status"))
                }.getOrDefault(ToolEventStatus.FAILED)
                add(
                    ToolExecutionEvent(
                        id = event.optLong("id"),
                        toolName = event.optString("toolName"),
                        purpose = event.optString("purpose"),
                        status = status,
                        resultSummary = event.optString("resultSummary"),
                        durationMs = if (event.isNull("durationMs")) null else event.optLong("durationMs")
                    )
                )
            }
        }
        val storedStatus = value.optString("processStatus").takeIf { it != "null" }
        val status = storedStatus?.let { runCatching { ConversationProcessStatus.valueOf(it) }.getOrNull() }
        val restoredStatus = if (status == ConversationProcessStatus.THINKING) ConversationProcessStatus.FAILED else status
        val thought = value.optString("thinkingText")
        ConversationMessage(
            id = value.optLong("id"),
            fromUser = value.optBoolean("fromUser"),
            text = value.optString("text").ifBlank {
                if (status == ConversationProcessStatus.THINKING) "应用关闭前，本轮生成尚未完成。" else ""
            },
            processStatus = restoredStatus,
            processSummary = if (status == ConversationProcessStatus.THINKING) "上一次生成因应用关闭而中断。" else value.optString("processSummary"),
            decisionSummary = value.optString("decisionSummary"),
            toolEvents = events,
            thinkingText = thought,
            showThinking = value.optBoolean("showThinking", true),
            thinkingFinishedTime = value.optLong("thinkingFinishedTime", -1L),
            timeline = buildList {
                if (thought.isNotBlank()) add(ThoughtTimelineItem.Thought(thought))
                events.forEach { add(ThoughtTimelineItem.ToolStep(it)) }
            }
        )
    }.getOrNull()
}
