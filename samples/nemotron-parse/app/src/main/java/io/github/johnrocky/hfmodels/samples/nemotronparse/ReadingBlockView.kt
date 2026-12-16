package io.github.johnrocky.hfmodels.samples.nemotronparse

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

internal class ReadingBlockView(context: Context, block: Block, color: Int) : LinearLayout(context) {
  private val copy = Button(context, null, android.R.attr.borderlessButtonStyle)

  init {
    orientation = VERTICAL
    setPadding(dp(8), dp(4), dp(8), dp(4))
    val header = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
    addView(header)
    header.addView(textView(block.label, true).apply { setTextColor(color); textSize = 13f },
      LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
    header.addView(copy.apply {
      text = "Copy source"
      isAllCaps = false
      visibility = GONE
      contentDescription = "Copy source for " + block.label
      setOnClickListener {
        checkNotNull(context.getSystemService(ClipboardManager::class.java))
          .setPrimaryClip(ClipData.newPlainText(block.label, block.text))
      }
    })

    val rows = if (block.label == "Table") ReadingOrder.table(block.text) else null
    if (rows == null) {
      addView(textView(ReadingOrder.text(block.text), false))
    } else {
      val columns = rows.maxOf { cells -> cells.sumOf { it.columns } }
      // Every row shares the column widths: wider for longer text, and long cells wrap to the width of the phone.
      val widths = FloatArray(columns) { 4f }
      for (cells in rows) {
        var at = 0
        for (cell in cells) {
          if (cell.columns == 1) widths[at] = maxOf(widths[at], cell.text.length.coerceAtMost(20).toFloat())
          at += cell.columns
        }
      }
      for (cells in rows) {
        var at = 0
        val row = LinearLayout(context).apply { weightSum = widths.sum() }
        addView(row, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        for (cell in cells) {
          val view = textView(cell.text, cell.bold).apply {
            textSize = 14f
            setPadding(dp(6), dp(5), dp(6), dp(5))
            background = GradientDrawable().apply {
              setColor(Color.TRANSPARENT)
              setStroke(dp(1), 0xffbecaca.toInt())
            }
          }
          row.addView(view, LayoutParams(0, LayoutParams.MATCH_PARENT,
            widths.slice(at until at + cell.columns).sum()))
          at += cell.columns
        }
      }
    }
  }

  override fun setSelected(selected: Boolean) {
    super.setSelected(selected)
    copy.visibility = if (selected) VISIBLE else GONE
  }

  private fun textView(value: String, bold: Boolean) = TextView(context).apply {
    text = value
    textSize = 15f
    setTextColor(0xff1c1b1f.toInt())
    if (bold) setTypeface(typeface, Typeface.BOLD)
  }

  private fun dp(n: Int) = (n * resources.displayMetrics.density + 0.5f).toInt()
}
