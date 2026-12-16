package io.github.johnrocky.hfmodels.samples.unlimitedocr

internal data class DisplayBounds(
  var left: Float = 0f,
  var top: Float = 0f,
  var right: Float = 0f,
  var bottom: Float = 0f,
) {
  val width: Float get() = right - left
  val height: Float get() = bottom - top

  fun intersects(other: DisplayBounds): Boolean =
    left < other.right && right > other.left && top < other.bottom && bottom > other.top

  fun place(x1: Int, y1: Int, x2: Int, y2: Int, scale: Int, result: DisplayBounds): DisplayBounds {
    val xScale = width / scale
    val yScale = height / scale
    result.set(
      left + x1 * xScale,
      top + y1 * yScale,
      left + x2 * xScale,
      top + y2 * yScale,
    )
    return result
  }

  fun set(left: Float, top: Float, right: Float, bottom: Float) {
    this.left = left
    this.top = top
    this.right = right
    this.bottom = bottom
  }
}

internal data class LayoutBox(val label: String, val left: Int, val top: Int, val right: Int, val bottom: Int) {
  fun onPage(page: DisplayBounds, result: DisplayBounds = DisplayBounds()) =
    page.place(left, top, right, bottom, 999, result)
}

internal data class LeaderLine(val startX: Float, val startY: Float, val endX: Float, val endY: Float)

internal object LayoutBoxes {
  private const val COORD = """(1000|\d{1,3})"""
  private val header = Regex(
    """^\h*(?:(<\|det\|>)|(?:<PAGE>\h*)?<BLOCK>)\h*([^\[\]<>]+?)(?:<LEVEL\d+>)?\h*""" +
      """\[\h*$COORD\h*,\h*$COORD\h*,\h*$COORD\h*,\h*$COORD\h*\]\h*""",
  )

  fun parse(output: String): List<LayoutBox> = output.lineSequence().mapNotNull { parseLine(it) }.toList()

  fun parseLine(line: String, coordinatesOnly: Boolean = false): LayoutBox? {
    val match = header.find(line) ?: return null
    if (!coordinatesOnly) {
      val delimiter = if (match.groups[1] != null) "<|/det|>" else "<FORK>"
      if (!line.startsWith(delimiter, match.range.last + 1)) return null
    }
    val (_, label, x1, y1, x2, y2) = match.destructured
    fun coordinate(value: String) = value.toInt().coerceAtMost(999)
    val box = LayoutBox(label.trim(), coordinate(x1), coordinate(y1), coordinate(x2), coordinate(y2))
    return box.takeIf { it.label.isNotEmpty() && it.left < it.right && it.top < it.bottom }
  }

  /** The label is in the left gutter, so the box's nearest edge is its left edge. */
  fun leaderLine(label: DisplayBounds, box: DisplayBounds): LeaderLine {
    val startY = (label.top + label.bottom) / 2f
    return LeaderLine(label.right, startY, box.left, startY.coerceIn(box.top, box.bottom))
  }

  /** The blocks are in top-to-bottom order. Labels can extend down the gutter on dense pages. */
  fun labelsInGutter(
    blocks: List<DisplayBounds>,
    page: DisplayBounds,
    width: Float,
    height: Float,
    gap: Float,
  ): List<DisplayBounds> {
    val right = page.left - gap
    var nextTop = page.top
    return blocks.map { block ->
      val top = maxOf(block.top, nextTop)
      val bottom = top + height
      nextTop = bottom + gap
      DisplayBounds(right - width, top, right, bottom)
    }
  }
}
