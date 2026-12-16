package io.github.johnrocky.hfmodels.samples.unlimitedocr

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.text.TextPaint
import android.text.TextUtils
import android.util.TypedValue
import android.view.View
import kotlin.math.ceil

internal class PagePreview(context: Context) : View(context) {
  var boxes: List<LayoutBox> = emptyList()
    set(value) {
      newestLabel = value.lastOrNull().takeIf { value.size > field.size }
      field = value.sortedBy(LayoutBox::top)
      requestLayout()
      invalidate()
    }

  var showLabels = true
    set(value) {
      field = value
      requestLayout()
      invalidate()
    }

  private var newestLabel: LayoutBox? = null
  private val newestBox: DisplayBounds?
    get() = newestLabel?.let { boxes.indexOf(it) }?.takeIf { it >= 0 }?.let { displayedBoxes.getOrNull(it) }
  private var bitmap: Bitmap? = null
  private var pagePixels: PagePixelBounds? = null
  private val source = Rect()
  private val destination = RectF()
  private var displayedBoxes = emptyList<DisplayBounds>()
  private var displayedLabels = emptyList<DisplayBounds>()
  private var leaderLines = emptyList<LeaderLine>()
  private var labelNames = emptyList<CharSequence>()
  private val density = resources.displayMetrics.density
  private val labelPadding = 3 * density
  private val labelGap = 5 * density
  private val picturePaint = Paint(Paint.FILTER_BITMAP_FLAG)
  private val outline = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    color = Color.rgb(46, 214, 140)
    style = Paint.Style.STROKE
    strokeWidth = 2.5f * density
  }
  private val labelBackground = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = outline.color }
  private val newest = Paint().apply { color = Color.argb(70, 46, 214, 140) }
  private val labelText = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
    color = Color.rgb(8, 30, 20)
    typeface = android.graphics.Typeface.DEFAULT_BOLD
    textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 11f, resources.displayMetrics)
  }

  fun setPage(bitmap: Bitmap?, bounds: PagePixelBounds? = null) {
    this.bitmap = bitmap
    pagePixels = bounds
    if (bounds != null) source.set(bounds.left, bounds.top, bounds.left + bounds.width, bounds.top + bounds.height)
    requestLayout()
    invalidate()
  }

  override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
    val width = MeasureSpec.getSize(widthMeasureSpec)
    val pixels = pagePixels
    if (pixels == null || width == 0) {
      setMeasuredDimension(width, 0)
      return
    }

    // Reserve the label column from the start, so the page does not jump when the first box arrives.
    val labelWidth = if (showLabels && pagePixels != null) {
      (maxOf(boxes.maxOfOrNull { labelText.measureText(it.label) } ?: 0f, labelText.measureText("image")) + 2 * labelPadding)
        .coerceAtMost(width / 4f)
    } else {
      0f
    }
    val gutter = if (labelWidth > 2 * labelPadding && labelWidth + 2 * labelGap < width) {
      labelWidth + 2 * labelGap
    } else {
      0f
    }
    val page = pixels.atWidth(width - gutter, gutter)
    destination.set(page.left, page.top, page.right, page.bottom)
    displayedBoxes = boxes.map { it.onPage(page) }
    displayedLabels = if (gutter > 0) {
      val metrics = labelText.fontMetrics
      LayoutBoxes.labelsInGutter(displayedBoxes, page, labelWidth, metrics.bottom - metrics.top + 2 * labelPadding, labelGap)
    } else {
      emptyList()
    }
    leaderLines = displayedLabels.mapIndexed { index, label -> LayoutBoxes.leaderLine(label, displayedBoxes[index]) }
    labelNames = if (displayedLabels.isEmpty()) emptyList() else boxes.map {
      TextUtils.ellipsize(it.label, labelText, labelWidth - 2 * labelPadding, TextUtils.TruncateAt.END)
    }
    val height = maxOf(page.bottom, displayedLabels.lastOrNull()?.bottom ?: 0f)
    setMeasuredDimension(width, resolveSize(ceil(height).toInt(), heightMeasureSpec))
  }

  override fun onDraw(canvas: Canvas) {
    val picture = bitmap ?: return
    canvas.drawBitmap(picture, source, destination, picturePaint)

    for (line in leaderLines) {
      canvas.drawLine(line.startX, line.startY, line.endX, line.endY, outline)
    }

    val save = canvas.save()
    canvas.clipRect(destination)
    for (box in displayedBoxes) {
      canvas.drawRect(box.left, box.top, box.right, box.bottom, outline)
    }
    // Tint the region the model located last, so the eye follows the read.
    newestBox?.let { canvas.drawRect(it.left, it.top, it.right, it.bottom, newest) }
    canvas.restoreToCount(save)

    val saveGutter = canvas.save()
    canvas.clipRect(0f, 0f, destination.left, height.toFloat())
    for ((index, label) in displayedLabels.withIndex()) {
      canvas.drawRect(label.left, label.top, label.right, label.bottom, labelBackground)
      val name = labelNames[index]
      canvas.drawText(name, 0, name.length, label.left + labelPadding, label.top + labelPadding - labelText.fontMetrics.top, labelText)
    }
    canvas.restoreToCount(saveGutter)
  }
}
