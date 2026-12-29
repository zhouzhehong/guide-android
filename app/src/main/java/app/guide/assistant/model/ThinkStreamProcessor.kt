package app.guide.assistant.model

/**
 * Separates Qwen-style reasoning from its visible answer while streaming.
 *
 * Supports explicit <think>...</think> blocks and Qwen streams that omit the opening
 * tag but retain </think>. For an ambiguous untagged prefix, text is provisionally
 * streamed into the collapsible reasoning area. If no closing tag arrives by EOS, it
 * is reclassified as an ordinary answer. This prevents reasoning from flashing into
 * the answer body while keeping the in-progress reasoning UI live.
 */
class ThinkStreamProcessor {
    companion object {
        private const val THINK_OPEN = "<think>"
        private const val THINK_CLOSE = "</think>"
        private const val MAX_TAG_PREFIX_LENGTH = 7
    }

    val thinkingStringBuilder = StringBuilder()
    val normalStringBuilder = StringBuilder()

    private val splitTagTailBuffer = StringBuilder()
    private var implicitReasoningCandidate = false
    private var hasFinishedThinking = false

    var isThinking: Boolean = false
        private set

    var generateBeginTime: Long = 0L
        private set

    var thinkTime: Long = -1L
        private set

    val thinkTimeMs: Long
        get() = thinkTime

    /** True while a no-opening-tag Qwen prefix is being held provisionally as reasoning. */
    val hasPendingReasoningPrelude: Boolean
        get() = implicitReasoningCandidate

    fun begin() {
        thinkingStringBuilder.clear()
        normalStringBuilder.clear()
        splitTagTailBuffer.clear()
        implicitReasoningCandidate = false
        hasFinishedThinking = false
        isThinking = false
        generateBeginTime = System.currentTimeMillis()
        thinkTime = -1L
    }

    /** Feed one UTF-8-decoded chunk. A null chunk marks native end-of-stream. */
    fun process(chunk: String?) {
        if (chunk == null) {
            if (splitTagTailBuffer.isNotEmpty()) {
                processText(splitTagTailBuffer.toString())
                splitTagTailBuffer.clear()
            }
            if (implicitReasoningCandidate) {
                // No closing think tag ever arrived: this was an ordinary untagged answer.
                normalStringBuilder.append(thinkingStringBuilder)
                thinkingStringBuilder.clear()
                implicitReasoningCandidate = false
                isThinking = false
            } else if (isThinking) {
                // An explicit opening tag establishes that the current stream is reasoning,
                // even if the model omitted its closing tag.
                finishThinking()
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
                val openIndex = if (implicitReasoningCandidate) rest.indexOf(THINK_OPEN) else -1
                val closeIndex = rest.indexOf(THINK_CLOSE)
                if (openIndex >= 0 && (closeIndex < 0 || openIndex < closeIndex)) {
                    // A delayed explicit opening tag means the provisional prefix was body text.
                    normalStringBuilder.append(thinkingStringBuilder)
                    thinkingStringBuilder.clear()
                    implicitReasoningCandidate = false
                    isThinking = false
                    if (openIndex > 0) normalStringBuilder.append(rest, 0, openIndex)
                    isThinking = true
                    hasFinishedThinking = false
                    rest = rest.substring(openIndex + THINK_OPEN.length)
                } else if (closeIndex >= 0) {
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
                        // An explicit open tag proves any preceding provisional prefix was body text.
                        if (implicitReasoningCandidate) {
                            normalStringBuilder.append(thinkingStringBuilder)
                            thinkingStringBuilder.clear()
                            implicitReasoningCandidate = false
                        }
                        if (openIndex > 0) {
                            normalStringBuilder.append(rest, 0, openIndex)
                        }
                        isThinking = true
                        hasFinishedThinking = false
                        rest = rest.substring(openIndex + THINK_OPEN.length)
                    }

                    closeIndex >= 0 -> {
                        // No opening tag: Qwen's prefix before this close tag is reasoning.
                        if (closeIndex > 0) {
                            thinkingStringBuilder.append(rest, 0, closeIndex)
                            implicitReasoningCandidate = true
                        }
                        isThinking = true
                        finishThinking()
                        rest = rest.substring(closeIndex + THINK_CLOSE.length)
                    }

                    hasFinishedThinking -> {
                        normalStringBuilder.append(rest)
                        return
                    }

                    else -> {
                        // Ambiguous prefix: stream provisionally into the collapsible thought UI.
                        thinkingStringBuilder.append(rest)
                        implicitReasoningCandidate = true
                        isThinking = true
                        return
                    }
                }
            }
        }
    }

    private fun finishThinking() {
        isThinking = false
        implicitReasoningCandidate = false
        hasFinishedThinking = true
        if (thinkTime < 0L) {
            thinkTime = (System.currentTimeMillis() - generateBeginTime).coerceAtLeast(0L)
        }
    }
}
