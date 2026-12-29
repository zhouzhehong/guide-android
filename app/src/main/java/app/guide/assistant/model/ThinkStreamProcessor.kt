package app.guide.assistant.model

/**
 * Incrementally separates Qwen-style thinking tags from the user-visible answer.
 *
 * It accepts both complete <think>...</think> blocks and Qwen streams that omit
 * the opening <think> tag and emit only </think>. A small suffix buffer protects
 * against either tag being split across adjacent native UTF-8 callbacks.
 */
class ThinkStreamProcessor {
    companion object {
        private const val THINK_OPEN = "<think>"
        private const val THINK_CLOSE = "</think>"
        private const val MAX_TAG_PREFIX_LENGTH = 7
    }

    val thinkingStringBuilder = StringBuilder()
    val normalStringBuilder = StringBuilder()

    private val pendingTextBuffer = StringBuilder()
    private val splitTagTailBuffer = StringBuilder()

    var isThinking: Boolean = false
        private set

    /** Qwen may omit the opening think tag; this prefix is withheld until its closing tag. */
    val hasPendingReasoningPrelude: Boolean
        get() = !isThinking && pendingTextBuffer.isNotEmpty()

    var generateBeginTime: Long = 0L
        private set

    var thinkTime: Long = -1L
        private set

    val thinkTimeMs: Long
        get() = thinkTime

    fun begin() {
        thinkingStringBuilder.clear()
        normalStringBuilder.clear()
        pendingTextBuffer.clear()
        splitTagTailBuffer.clear()
        isThinking = false
        generateBeginTime = System.currentTimeMillis()
        thinkTime = -1L
    }

    /**
     * Feed one UTF-8-decoded chunk. A null chunk is the native end-of-stream marker.
     */
    fun process(chunk: String?) {
        if (chunk == null) {
            if (splitTagTailBuffer.isNotEmpty()) {
                processText(splitTagTailBuffer.toString())
                splitTagTailBuffer.clear()
            }
            if (isThinking) {
                finishThinking()
            } else if (pendingTextBuffer.isNotEmpty()) {
                // Until a closing think tag arrives, Qwen may still be streaming reasoning
                // without an opening <think> tag. Keep that prefix out of the visible answer.
                normalStringBuilder.append(pendingTextBuffer)
                pendingTextBuffer.clear()
            }
            return
        }
        if (chunk.isEmpty()) return

        val combined = buildString(splitTagTailBuffer.length + chunk.length) {
            append(splitTagTailBuffer)
            append(chunk)
        }
        splitTagTailBuffer.clear()

        val holdLength = longestPossibleTagSuffix(combined)
        val safeEnd = combined.length - holdLength
        if (safeEnd > 0) {
            processText(combined.substring(0, safeEnd))
        }
        if (holdLength > 0) {
            splitTagTailBuffer.append(combined, safeEnd, combined.length)
        }
    }

    private fun longestPossibleTagSuffix(value: String): Int {
        val maxLength = minOf(MAX_TAG_PREFIX_LENGTH, value.length)
        for (length in maxLength downTo 1) {
            val suffix = value.substring(value.length - length)
            if (THINK_OPEN.startsWith(suffix) || THINK_CLOSE.startsWith(suffix)) {
                return length
            }
        }
        return 0
    }

    private fun processText(value: String) {
        var rest = value
        while (rest.isNotEmpty()) {
            if (isThinking) {
                val closeIndex = rest.indexOf(THINK_CLOSE)
                if (closeIndex >= 0) {
                    if (closeIndex > 0) {
                        thinkingStringBuilder.append(rest, 0, closeIndex)
                    }
                    finishThinking()
                    rest = rest.substring(closeIndex + THINK_CLOSE.length)
                } else {
                    thinkingStringBuilder.append(rest)
                    return
                }
            } else {
                val openIndex = rest.indexOf(THINK_OPEN)
                val closeIndex = rest.indexOf(THINK_CLOSE)

                when {
                    openIndex >= 0 && (closeIndex < 0 || openIndex < closeIndex) -> {
                        // Any buffered prefix before an explicit opening tag is final output.
                        if (pendingTextBuffer.isNotEmpty()) {
                            normalStringBuilder.append(pendingTextBuffer)
                            pendingTextBuffer.clear()
                        }
                        if (openIndex > 0) {
                            normalStringBuilder.append(rest, 0, openIndex)
                        }
                        isThinking = true
                        rest = rest.substring(openIndex + THINK_OPEN.length)
                    }

                    closeIndex >= 0 -> {
                        val textBeforeClose = rest.substring(0, closeIndex)
                        // Some Qwen 3.5 streams start with reasoning and omit <think>.
                        // This prefix was intentionally held back from normalStringBuilder.
                        thinkingStringBuilder.append(pendingTextBuffer)
                        thinkingStringBuilder.append(textBeforeClose)
                        pendingTextBuffer.clear()
                        finishThinking()
                        rest = rest.substring(closeIndex + THINK_CLOSE.length)
                    }

                    else -> {
                        // Ambiguous prelude: hold until </think> proves it was reasoning,
                        // or end-of-stream proves this was an ordinary answer without think tags.
                        pendingTextBuffer.append(rest)
                        return
                    }
                }
            }
        }
    }

    private fun finishThinking() {
        isThinking = false
        if (thinkTime < 0L) {
            thinkTime = (System.currentTimeMillis() - generateBeginTime).coerceAtLeast(0L)
        }
    }
}
