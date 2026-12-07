package io.github.johnrocky.hfmodels.samples.look

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.view.View
import android.view.animation.DecelerateInterpolator
import kotlin.math.min

/**
 * The scene screen's picture: the photo fitted into the view, and the boxes a model found. [reveal] dims the rest of
 * the photo and flies each box in from the whole picture onto its object (450 ms), with a label tag on its corner.
 * [scan] runs a light sweep over the photo while the model works, so the screen shows that something is happening
 * without a spinner.
 */
class SpotlightView(context: Context) : View(context) {
    private var bitmap: Bitmap? = null
    private var boxes: List<Box> = emptyList()
    private var progress = 0f
    private var scanning = false
    private var scanPhase = 0f
    private val photoRect = RectF()

    private val density = resources.displayMetrics.density
    private val accent = Color.rgb(255, 214, 10)
    private val dim = Paint().apply { color = Color.argb(150, 0, 0, 0) }
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; color = accent; strokeWidth = 4f * density; strokeJoin = Paint.Join.ROUND
    }
    private val glow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; color = Color.argb(90, 255, 214, 10); strokeWidth = 12f * density
    }
    private val tagBg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = accent }
    private val tagText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.BLACK; textSize = 18f * density; typeface = Typeface.DEFAULT_BOLD
    }
    private val scanPaint = Paint().apply { color = Color.argb(60, 255, 255, 255) }
    private var animator: ValueAnimator? = null
    private var scanAnimator: ValueAnimator? = null

    fun setPhoto(b: Bitmap?) {
        bitmap = b; boxes = emptyList(); progress = 0f; invalidate()
    }

    fun clearBoxes() {
        animator?.cancel(); boxes = emptyList(); progress = 0f; invalidate()
    }

    fun scan(on: Boolean) {
        if (on == scanning) return
        scanning = on
        scanAnimator?.cancel()
        if (on) {
            scanAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 1400; repeatCount = ValueAnimator.INFINITE
                addUpdateListener { scanPhase = it.animatedValue as Float; invalidate() }
                start()
            }
        } else invalidate()
    }

    fun reveal(found: List<Box>) {
        scan(false)
        boxes = found
        animator?.cancel()
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 450; interpolator = DecelerateInterpolator(1.6f)
            addUpdateListener { progress = it.animatedValue as Float; invalidate() }
            start()
        }
    }

    override fun onDraw(canvas: Canvas) {
        val b = bitmap ?: return
        val k = min(width.toFloat() / b.width, height.toFloat() / b.height)
        val w = b.width * k
        val h = b.height * k
        photoRect.set((width - w) / 2f, (height - h) / 2f, (width + w) / 2f, (height + h) / 2f)
        canvas.drawBitmap(b, null, photoRect, null)

        if (scanning) {
            val y = photoRect.top + photoRect.height() * scanPhase
            canvas.drawRect(photoRect.left, y - 40f * density, photoRect.right, y, scanPaint)
        }
        if (boxes.isEmpty() || progress <= 0f) return

        val targets = boxes.map { bx ->
            RectF(
                lerp(photoRect.left, photoRect.left + bx.x1 * w, progress),
                lerp(photoRect.top, photoRect.top + bx.y1 * h, progress),
                lerp(photoRect.right, photoRect.left + bx.x2 * w, progress),
                lerp(photoRect.bottom, photoRect.top + bx.y2 * h, progress),
            )
        }
        // Dim everything but the boxes.
        val save = canvas.save()
        val hole = Path().apply { targets.forEach { addRoundRect(it, 10f * density, 10f * density, Path.Direction.CW) } }
        canvas.clipOutPath(hole)
        dim.alpha = (150 * progress).toInt()
        canvas.drawRect(photoRect, dim)
        canvas.restoreToCount(save)

        for ((i, r) in targets.withIndex()) {
            canvas.drawRoundRect(r, 10f * density, 10f * density, glow)
            canvas.drawRoundRect(r, 10f * density, 10f * density, stroke)
            if (progress >= 1f) {
                val label = boxes[i].label.ifBlank { "found" }
                val pad = 8f * density
                val tw = tagText.measureText(label)
                val th = tagText.textSize
                val top = if (r.top - th - 2 * pad >= photoRect.top) r.top - th - 2 * pad else r.bottom
                val left = r.left.coerceAtMost(photoRect.right - tw - 2 * pad).coerceAtLeast(photoRect.left)
                canvas.drawRoundRect(RectF(left, top, left + tw + 2 * pad, top + th + 2 * pad), 8f * density, 8f * density, tagBg)
                canvas.drawText(label, left + pad, top + pad + th * 0.85f, tagText)
            }
        }
    }

    private fun lerp(a: Float, b: Float, t: Float) = a + (b - a) * t
}
