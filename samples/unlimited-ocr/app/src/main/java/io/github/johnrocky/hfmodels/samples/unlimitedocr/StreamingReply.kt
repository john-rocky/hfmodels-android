package io.github.johnrocky.hfmodels.samples.unlimitedocr

/** Tracks the first closing bracket on each line across arbitrary callback boundaries. */
internal class StreamingReply {
  private val raw = StringBuilder()
  private var lineStart = 0
  private var sawBracket = false

  val text: String get() = raw.toString()

  fun append(chunk: String): List<LayoutBox> {
    val start = raw.length
    raw.append(chunk)
    return buildList {
      for (index in start until raw.length) {
        when (raw[index]) {
          '\r', '\n' -> {
            lineStart = index + 1
            sawBracket = false
          }
          ']' -> if (!sawBracket) {
            sawBracket = true
            val line = raw.substring(lineStart, index + 1)
            LayoutBoxes.parseLine(line, coordinatesOnly = true)?.let { add(it) }
          }
        }
      }
    }
  }
}
