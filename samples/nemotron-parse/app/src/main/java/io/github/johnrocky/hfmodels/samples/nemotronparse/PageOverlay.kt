package io.github.johnrocky.hfmodels.samples.nemotronparse

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View

class PageOverlay(context: Context, val page: PageResult, private val select: (Int) -> Unit) : View(context) {
  private val brush = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
  var selected = -1
    set(value) { field = value; invalidate() }
  private val frame = RectF()
  private fun scale() = width.toFloat() / page.photo.width
  private val density = resources.displayMetrics.density
  private val colors = listOf("#166C70", "#913F23", "#365EB0", "#7C428A", "#16672E", "#A1284C", "#80600C")
  fun color(label: String) = Color.parseColor(colors[Math.floorMod(label.hashCode(), colors.size)])

  init { contentDescription = "Layout of ${page.name}"; isClickable = true }
  override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
    val w = MeasureSpec.getSize(widthMeasureSpec)
    setMeasuredDimension(w, (w.toDouble() * page.photo.height / page.photo.width).toInt().coerceAtLeast(1))
  }
  override fun onDraw(canvas: Canvas) {
    brush.style = Paint.Style.FILL
    brush.color = Color.WHITE
    frame.set(0f, 0f, width.toFloat(), height.toFloat())
    canvas.drawBitmap(page.photo, null, frame, brush)
    val s = scale()
    page.blocks.forEachIndexed { index, block ->
      val (x1, y1, x2, y2) = block.box
      frame.set(x1.toFloat()*s, y1.toFloat()*s, x2.toFloat()*s, y2.toFloat()*s)
      brush.color = color(block.label)
      if (index == selected) {
        brush.style = Paint.Style.FILL
        brush.alpha = 48
        canvas.drawRect(frame, brush)
      }
      brush.style = Paint.Style.STROKE
      brush.alpha = 255
      brush.strokeWidth = density * (if (index == selected) 3 else 1.5f).toFloat()
      canvas.drawRect(frame, brush)
    }
  }
  override fun performClick(): Boolean { super.performClick(); return true }
  override fun onTouchEvent(event: MotionEvent): Boolean {
    if (event.actionMasked == MotionEvent.ACTION_UP) {
      performClick()
      val x = event.x / scale()
      val y = event.y / scale()
      // If boxes overlap, select the smallest region containing the tap.
      val hit = page.blocks.indices.filter { i ->
        val b = page.blocks[i].box
        x.toDouble() in b[0]..b[2] && y.toDouble() in b[1]..b[3]
      }.minByOrNull { i -> val b = page.blocks[i].box; (b[2] - b[0]) * (b[3] - b[1]) }
      if (hit != null) select(hit)
    }
    return true
  }
}
