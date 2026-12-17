package io.github.johnrocky.modelshelf

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight

private val headingLine = Regex("^ {0,3}#{1,6} +(.+?)(?: +#+)?$")
private val bulletLine = Regex("^( *)(?:[-*+] +)(.*)$")
private val bold = Regex("""(\*\*|__)(.+?)\1""", RegexOption.DOT_MATCHES_ALL)
private val boldStyle = SpanStyle(fontWeight = FontWeight.Bold)

internal fun answerMarkdown(markdown: String) = buildAnnotatedString {
    val headings = mutableListOf<IntRange>()
    val raw = buildString {
        val lines = markdown.lines()
        lines.forEachIndexed { index, value ->
            val line = value.trimEnd()
            val heading = headingLine.matchEntire(line)
            val bullet = bulletLine.matchEntire(line)
            when {
                heading != null -> {
                    val start = length
                    append(heading.groupValues[1])
                    headings += start until length
                }
                bullet != null -> append(bullet.groupValues[1] + "• " + bullet.groupValues[2])
                else -> append(line)
            }
            if (index < lines.lastIndex) append('\n')
        }
    }
    val matches = bold.findAll(raw).toList()
    val markers = matches.flatMap { match ->
        val size = match.groupValues[1].length
        listOf(match.range.first until match.range.first + size, match.range.last - size + 1..match.range.last)
    }
    fun position(index: Int) = index - markers.sumOf { range ->
        (index - range.first).coerceIn(0, range.last - range.first + 1)
    }
    append(bold.replace(raw) { it.groupValues[2] })
    headings.forEach { addStyle(boldStyle, position(it.first), position(it.last + 1)) }
    matches.forEach { addStyle(boldStyle, position(it.range.first), position(it.range.last + 1)) }
}

@Composable
fun MarkdownAnswer(markdown: String, modifier: Modifier = Modifier) {
    Text(remember(markdown) { answerMarkdown(markdown) }, modifier, style = MaterialTheme.typography.bodyLarge)
}
