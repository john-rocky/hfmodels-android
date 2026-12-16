package io.github.johnrocky.hfmodels.samples.nemotronparse

/** Display-only formatting. The Block retains the exact decoded source for copying and export. */
internal object ReadingOrder {
  data class Cell(val text: String, val columns: Int = 1, val bold: Boolean = false)

  private val bold = Regex("""\*\*(.+?)\*\*""", RegexOption.DOT_MATCHES_ALL)
  private val lineBreak = Regex("""<br\s*/?>[ \t]?""", RegexOption.IGNORE_CASE)
  private val heading = Regex("""^#{1,6}[ \t]+""", RegexOption.MULTILINE)
  private val preamble = Regex("""^\\begin\{tabular\}\s*\{""")
  private val escaped = Regex("""\\([&%$#_])""")
  private val span = Regex("""\\multicolumn\{([1-9][0-9]*)\}\{[^{}]*\}\{(.*)\}""", RegexOption.DOT_MATCHES_ALL)

  fun text(source: String): String =
    heading.replace(lineBreak.replace(bold.replace(source) { it.groupValues[1] }, "\n"), "")

  private fun cell(source: String): Cell {
    val trimmed = source.trim()
    val spanning = span.matchEntire(trimmed)
    val content = spanning?.groupValues?.get(2) ?: trimmed
    val columns = spanning?.groupValues?.get(1)?.toIntOrNull()?.coerceIn(1, 1024) ?: 1
    return Cell(text(content).replace(escaped) { it.groupValues[1] },
      columns, bold.matches(content))
  }

  /** Split top-level TeX separators only. Escaped ampersands and braced cell contents stay together. */
  fun table(source: String): List<List<Cell>>? {
    val raw = source.trim()
    val start = preamble.find(raw) ?: return null
    val end = """\end{tabular}"""
    if (!raw.endsWith(end)) return null
    val limit = raw.length - end.length
    var i = start.range.last + 1
    var depth = 1
    while (i < limit && depth > 0) {
      when (raw[i++]) {
        '{' -> depth++
        '}' -> depth--
        '\\' -> if (i < limit) i++
      }
    }
    if (depth != 0) return null

    val rows = mutableListOf<List<Cell>>()
    val row = mutableListOf<Cell>()
    val value = StringBuilder()
    fun endCell() { row.add(cell(value.toString())); value.clear() }
    fun endRow() {
      if (row.isNotEmpty() || value.isNotBlank()) {
        endCell()
        rows.add(row.toList())
        row.clear()
      }
      value.clear()
    }
    while (i < limit) {
      val ch = raw[i++]
      when {
        ch == '\\' && i < limit -> {
          val next = raw[i++]
          if (next == '\\' && depth == 0) endRow() else value.append(ch).append(next)
        }
        ch == '&' && depth == 0 -> endCell()
        else -> {
          if (ch == '{') depth++ else if (ch == '}') depth--
          if (depth < 0) return null
          value.append(ch)
        }
      }
    }
    if (depth != 0) return null
    endRow()
    return rows.takeIf { it.isNotEmpty() }
  }
}
