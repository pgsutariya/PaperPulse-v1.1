package com.example.ui.screens.hub

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.example.ui.theme.LocalTradingColors

/**
 * The small Markdown subset the lessons use, parsed into blocks and drawn with Compose:
 * `#`/`##`/`###` headings, paragraphs, `-` and `1.` lists, `>` notes, pipe tables, and inline
 * `**bold**`, `*italic*`, `` `code` `` and `[text](target)` links. A target of `lesson:slug`
 * opens another lesson; anything else opens in the browser.
 *
 * `web/learn.js` renders the same files for the web, so a lesson reads the same in both.
 */
sealed interface MdBlock {
    data class Heading(val level: Int, val text: String) : MdBlock
    data class Paragraph(val text: String) : MdBlock
    data class Bullets(val items: List<String>, val ordered: Boolean) : MdBlock
    data class Note(val text: String) : MdBlock
    data class Table(val header: List<String>, val rows: List<List<String>>) : MdBlock
}

object LessonMarkdown {

    private fun cells(line: String) = line.trim().trim('|').split('|').map { it.trim() }
    private val ORDERED = Regex("^\\d+\\.\\s+")

    fun parse(md: String): List<MdBlock> {
        val out = ArrayList<MdBlock>()
        val lines = md.replace("\r\n", "\n").lines()
        var i = 0
        val para = StringBuilder()
        fun flush() {
            if (para.isNotBlank()) out += MdBlock.Paragraph(para.toString().trim())
            para.setLength(0)
        }
        while (i < lines.size) {
            val line = lines[i]
            val t = line.trim()
            when {
                t.isEmpty() -> { flush(); i++ }
                t.startsWith("#") -> {
                    flush()
                    val level = t.takeWhile { it == '#' }.length.coerceIn(1, 3)
                    out += MdBlock.Heading(level, t.drop(level).trim())
                    i++
                }
                t.startsWith(">") -> {
                    flush()
                    val sb = StringBuilder()
                    while (i < lines.size && lines[i].trim().startsWith(">")) {
                        sb.append(lines[i].trim().removePrefix(">").trim()).append(' ')
                        i++
                    }
                    out += MdBlock.Note(sb.toString().trim())
                }
                t.startsWith("|") -> {
                    flush()
                    val rows = ArrayList<List<String>>()
                    while (i < lines.size && lines[i].trim().startsWith("|")) {
                        rows += cells(lines[i])
                        i++
                    }
                    val body = rows.drop(1).filterNot { r -> r.all { c -> c.matches(Regex(":?-{2,}:?")) } }
                    out += MdBlock.Table(rows.firstOrNull().orEmpty(), body)
                }
                t.startsWith("- ") || ORDERED.containsMatchIn(t) -> {
                    flush()
                    val ordered = !t.startsWith("- ")
                    val items = ArrayList<String>()
                    while (i < lines.size) {
                        val l = lines[i].trim()
                        if (!ordered && l.startsWith("- ")) items += l.drop(2).trim()
                        else if (ordered && ORDERED.containsMatchIn(l)) items += l.replaceFirst(ORDERED, "").trim()
                        else if (l.isNotEmpty() && lines[i].startsWith("  ") && items.isNotEmpty()) items[items.lastIndex] = items.last() + " " + l
                        else break
                        i++
                    }
                    out += MdBlock.Bullets(items, ordered)
                }
                else -> {
                    if (para.isNotEmpty()) para.append(' ')
                    para.append(t)
                    i++
                }
            }
        }
        flush()
        return out
    }

    private val INLINE = Regex("\\*\\*(.+?)\\*\\*|\\*(.+?)\\*|`(.+?)`|\\[(.+?)]\\((.+?)\\)")

    fun inline(text: String, linkColor: Color, onLesson: (String) -> Unit): AnnotatedString = buildAnnotatedString {
        var last = 0
        for (m in INLINE.findAll(text)) {
            append(text.substring(last, m.range.first))
            val (bold, italic, code, label, target) = m.destructured
            when {
                bold.isNotEmpty() -> withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(bold) }
                italic.isNotEmpty() -> withStyle(SpanStyle(fontStyle = FontStyle.Italic)) { append(italic) }
                code.isNotEmpty() -> withStyle(SpanStyle(fontFamily = FontFamily.Monospace)) { append(code) }
                label.isNotEmpty() -> {
                    val styles = TextLinkStyles(SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline))
                    val link = if (target.startsWith("lesson:")) {
                        LinkAnnotation.Clickable(target, styles) { onLesson(target.removePrefix("lesson:")) }
                    } else {
                        LinkAnnotation.Url(target, styles)
                    }
                    pushLink(link)
                    append(label)
                    pop()
                }
            }
            last = m.range.last + 1
        }
        append(text.substring(last))
    }
}

@Composable
fun MarkdownView(md: String, onLesson: (String) -> Unit, modifier: Modifier = Modifier) {
    val blocks = androidx.compose.runtime.remember(md) { LessonMarkdown.parse(md) }
    val link = MaterialTheme.colorScheme.primary
    val colors = LocalTradingColors.current
    Column(modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        blocks.forEach { b ->
            when (b) {
                is MdBlock.Heading -> Text(
                    LessonMarkdown.inline(b.text, link, onLesson),
                    style = when (b.level) {
                        1 -> MaterialTheme.typography.headlineSmall
                        2 -> MaterialTheme.typography.titleLarge
                        else -> MaterialTheme.typography.titleMedium
                    },
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(top = if (b.level == 1) 0.dp else 6.dp)
                )
                is MdBlock.Paragraph -> Text(LessonMarkdown.inline(b.text, link, onLesson), style = MaterialTheme.typography.bodyLarge)
                is MdBlock.Bullets -> Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    b.items.forEachIndexed { idx, item ->
                        Row {
                            Text(if (b.ordered) "${idx + 1}." else "•", modifier = Modifier.width(22.dp), style = MaterialTheme.typography.bodyLarge)
                            Text(LessonMarkdown.inline(item, link, onLesson), style = MaterialTheme.typography.bodyLarge)
                        }
                    }
                }
                is MdBlock.Note -> Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = colors.amber.copy(alpha = 0.10f),
                    border = BorderStroke(1.dp, colors.amber.copy(alpha = 0.4f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(LessonMarkdown.inline(b.text, link, onLesson), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(10.dp))
                }
                is MdBlock.Table -> Surface(
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, colors.border),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(Modifier.horizontalScroll(rememberScrollState()).padding(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            b.header.forEach { h -> Text(LessonMarkdown.inline(h, link, onLesson), fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelLarge, modifier = Modifier.width(140.dp)) }
                        }
                        b.rows.forEach { r ->
                            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                r.forEach { c -> Text(LessonMarkdown.inline(c, link, onLesson), style = MaterialTheme.typography.bodySmall, modifier = Modifier.width(140.dp)) }
                            }
                        }
                    }
                }
            }
        }
    }
}
