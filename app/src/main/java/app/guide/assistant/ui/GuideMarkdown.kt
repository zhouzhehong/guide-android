package app.guide.assistant.ui

import android.graphics.Typeface
import android.content.Context
import android.text.method.LinkMovementMethod
import android.widget.TextView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import app.guide.assistant.R
import io.noties.markwon.Markwon
import io.noties.markwon.ext.tables.TablePlugin

@Composable
internal fun GuideMarkdown(
    markdown: String,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val markwon = remember(context.applicationContext) {
        GuideMarkdownRenderer.get(context.applicationContext)
    }
    if (markdown.isNotBlank()) {
        AndroidView(
            modifier = modifier.fillMaxWidth(),
            factory = { viewContext ->
                TextView(viewContext).apply {
                    setTextColor(Color(0xFF202124).toArgb())
                    textSize = 15.5f
                    typeface = GuideMarkdownRenderer.getTypeface(context)
                    includeFontPadding = false
                    setLineSpacing(4f * resources.displayMetrics.density, 1.18f)
                    movementMethod = LinkMovementMethod.getInstance()
                    linksClickable = true
                }
            },
            update = { textView ->
                if (textView.tag != markdown) {
                    val normalized = GuideMarkdownPreprocessor.prepare(markdown)
                    markwon.setMarkdown(textView, normalized)
                    textView.tag = markdown
                }
            }
        )
    }
}

/**
 * Conservative cleanup before Markwon parses the response.
 *
 * It normalizes transport line endings and common heading/list markers while
 * leaving fenced code, links, inline code and table contents untouched.
 */
private object GuideMarkdownRenderer {
    @Volatile
    private var cached: Markwon? = null
    @Volatile
    private var cachedTypeface: Typeface? = null

    fun getTypeface(context: Context): Typeface {
        cachedTypeface?.let { return it }
        return synchronized(this) {
            cachedTypeface ?: context.applicationContext.resources
                .getFont(R.font.pingfangsc_medium)
                .also { cachedTypeface = it }
        }
    }

    fun get(context: Context): Markwon {
        cached?.let { return it }
        return synchronized(this) {
            cached ?: Markwon.builder(context.applicationContext)
                .usePlugin(TablePlugin.create(context.applicationContext))
                .build()
                .also { cached = it }
        }
    }
}

internal object GuideMarkdownPreprocessor {
    private val fenceStart = Regex("^ {0,3}(" + 0x60.toChar() + "{3,}|~{3,})")
    private val fenceEnd = Regex("^ {0,3}(" + 0x60.toChar() + "{3,}|~{3,})[ \\t]*$")
    private val compactHeading = Regex("""^( {0,3}#{1,6})(\S.*)$""")
    private val unicodeBullet = Regex("""^(\s*)[•●]\s+(.+)$""")
    private val unicodeNumber = Regex("""^(\s*)(\d+)[、)]\s+(.+)$""")
    private val heading = Regex("""^ {0,3}#{1,6}(?:\s|$)""")
    private val listItem = Regex("""^ {0,3}(?:[-+*]\s+|\d+[.)]\s+)""")

    fun prepare(source: String): String {
        if (source.isBlank()) return ""

        val output = StringBuilder(source.length + 32)
        var fenceCharacter: Char? = null
        var fenceLength = 0
        var previousWasBlank = true
        var previousWasListItem = false
        var previousWasTableRow = false

        for (rawLine in source.lineSequence()) {
            val line = rawLine
            val fenceMatch = fenceStart.find(line)

            if (fenceCharacter != null) {
                output.append(line).append('\n')
                val closingMarker = fenceEnd.find(line)?.groupValues?.getOrNull(1)
                if (
                    closingMarker != null &&
                    closingMarker.firstOrNull() == fenceCharacter &&
                    closingMarker.length >= fenceLength
                ) {
                    fenceCharacter = null
                    fenceLength = 0
                }
                previousWasBlank = line.isBlank()
                previousWasListItem = false
                previousWasTableRow = false
                continue
            }

            if (fenceMatch != null) {
                if (output.isNotEmpty() && !previousWasBlank) output.append('\n')
                val marker = fenceMatch.groupValues[1]
                fenceCharacter = marker.first()
                fenceLength = marker.length
                output.append(line).append('\n')
                previousWasBlank = false
                previousWasListItem = false
                continue
            }

            val normalized = when {
                compactHeading.matches(line) -> compactHeading.replace(line, "$1 $2")
                unicodeBullet.matches(line) -> unicodeBullet.replace(line, "$1- $2")
                unicodeNumber.matches(line) -> unicodeNumber.replace(line, "$1$2. $3")
                else -> line
            }

            val isHeading = heading.containsMatchIn(normalized)
            val isListItem = listItem.containsMatchIn(normalized)
            val isTableRow = normalized.trimStart().startsWith("|")
            val needsSeparation = isHeading ||
                (isListItem && !previousWasListItem) ||
                (isTableRow && !previousWasTableRow)
            if (
                needsSeparation &&
                output.isNotEmpty() &&
                !previousWasBlank
            ) {
                output.append('\n')
            }

            if (normalized.isBlank()) {
                if (output.isNotEmpty() && !previousWasBlank) output.append('\n')
                previousWasBlank = true
                previousWasListItem = false
                previousWasTableRow = false
            } else {
                output.append(normalized).append('\n')
                previousWasBlank = false
                previousWasListItem = isListItem
                previousWasTableRow = isTableRow
            }
        }

        if (fenceCharacter != null) {
            output.append(fenceCharacter.toString().repeat(fenceLength.coerceAtLeast(3))).append('\n')
        }

        while (output.isNotEmpty() && output[output.length - 1] == '\n') {
            output.setLength(output.length - 1)
        }
        return output.toString()
    }
}
