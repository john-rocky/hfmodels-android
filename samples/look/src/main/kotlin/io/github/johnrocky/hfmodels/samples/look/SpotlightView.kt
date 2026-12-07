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
 * without a spinner. With [zoomOnReveal] and one box, the view then moves in on the box (700 ms) so a small find fills
 * the screen.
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
    private val photoPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val dim = Paint().apply { color = Color.argb(150, 0, 0, 0) }
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; color = accent; strokeWidth = 4f * density; strokeJoin = Paint.Join.ROUND
    }
    private val glow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; color = Color.argb(90, 255, 214, 10); strokeWidth = 12f * density
    }
    private val tagBg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = accent }
    private val tagText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.BLACK; textSize = 30f * density; typeface = Typeface.DEFAULT_BOLD
    }
    private val scanPaint = Paint().apply { color = Color.argb(70, 255, 214, 10) }
    private val scanEdge = Paint().apply { color = Color.rgb(255, 214, 10); strokeWidth = 3f * resources.displayMetrics.density }
    private var animator: ValueAnimator? = null
    private var zoomAnimator: ValueAnimator? = null
    private var zoom = 0f
    var zoomOnReveal = false
    private var scanAnimator: ValueAnimator? = null

    fun setPhoto(b: Bitmap?) {
        zoomAnimator?.cancel(); zoom = 0f
        bitmap = b; boxes = emptyList(); progress = 0f; invalidate()
    }

    fun clearBoxes() {
        animator?.cancel(); zoomAnimator?.cancel(); zoom = 0f
        boxes = emptyList(); progress = 0f; invalidate()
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
            if (zoomOnReveal && found.size == 1) addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) {
                    zoomAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
                        startDelay = 350; duration = 700
                        interpolator = android.view.animation.AccelerateDecelerateInterpolator()
                        addUpdateListener { zoom = it.animatedValue as Float; invalidate() }
                        start()
                    }
                }
            })
            start()
        }
    }

    override fun onDraw(canvas: Canvas) {
        val b = bitmap ?: return
        val k = min(width.toFloat() / b.width, height.toFloat() / b.height)
        val w = b.width * k
        val h = b.height * k
        photoRect.set((width - w) / 2f, (height - h) / 2f, (width + w) / 2f, (height + h) / 2f)

        // The zoom moves the photo only; the box, its glow and its tag are drawn at screen size on top.
        val m = android.graphics.Matrix()
        if (zoom > 0f && boxes.size == 1) {
            val bx = boxes[0]
            val bw = (bx.x2 - bx.x1) * w
            val bh = (bx.y2 - bx.y1) * h
            val cx = photoRect.left + (bx.x1 + bx.x2) / 2f * w
            val cy = photoRect.top + (bx.y1 + bx.y2) / 2f * h
            val target = min(2f, min(0.55f * width / bw, 0.45f * height / bh)).coerceAtLeast(1f)
            val sc = 1f + (target - 1f) * zoom
            m.postScale(sc, sc, cx, cy)
            m.postTranslate((width / 2f - cx) * zoom, (height / 2f - cy) * zoom)
            // Keep the photo covering the view where it is large enough to: no black edge slides in.
            val r = RectF(photoRect).also { m.mapRect(it) }
            val dx = when {
                r.width() >= width && r.left > 0f -> -r.left
                r.width() >= width && r.right < width -> width - r.right
                r.width() < width -> (width - r.width()) / 2f - r.left
                else -> 0f
            }
            val dy = when {
                r.height() >= height && r.top > 0f -> -r.top
                r.height() >= height && r.bottom < height -> height - r.bottom
                r.height() < height -> (height - r.height()) / 2f - r.top
                else -> 0f
            }
            m.postTranslate(dx, dy)
        }
        val shown = RectF(photoRect).also { m.mapRect(it) }
        canvas.save()
        canvas.clipRect(0f, 0f, width.toFloat(), height.toFloat())
        canvas.drawBitmap(b, null, shown, photoPaint)
        canvas.restore()

        if (scanning) {
            val y = photoRect.top + photoRect.height() * scanPhase
            canvas.drawRect(photoRect.left, maxOf(photoRect.top, y - 90f * density), photoRect.right, y, scanPaint)
            canvas.drawLine(photoRect.left, y, photoRect.right, y, scanEdge)
        }
        if (boxes.isEmpty() || progress <= 0f) return

        val targets = boxes.map { bx ->
            val r = RectF(
                lerp(photoRect.left, photoRect.left + bx.x1 * w, progress),
                lerp(photoRect.top, photoRect.top + bx.y1 * h, progress),
                lerp(photoRect.right, photoRect.left + bx.x2 * w, progress),
                lerp(photoRect.bottom, photoRect.top + bx.y2 * h, progress),
            )
            m.mapRect(r); r
        }
        // Dim everything but the boxes.
        val save = canvas.save()
        val hole = Path().apply { targets.forEach { addRoundRect(it, 10f * density, 10f * density, Path.Direction.CW) } }
        canvas.clipOutPath(hole)
        dim.alpha = (150 * progress).toInt()
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), dim)
        canvas.restoreToCount(save)

        for ((i, r) in targets.withIndex()) {
            canvas.drawRoundRect(r, 10f * density, 10f * density, glow)
            canvas.drawRoundRect(r, 10f * density, 10f * density, stroke)
            if (progress >= 1f) {
                val label = boxes[i].label.ifBlank { "found" }
                val pad = 10f * density
                // The label is the model's output: 30 sp so it reads at a phone's width in a feed, smaller only
                // when a long one would not fit across the view.
                tagText.textSize = 30f * density
                val room = width - 2 * pad - 8f * density
                if (tagText.measureText(label) > room) tagText.textSize *= room / tagText.measureText(label)
                val tw = tagText.measureText(label)
                val th = tagText.textSize
                val top = if (r.top - th - 2 * pad >= 0f) r.top - th - 2 * pad else r.bottom
                val left = r.left.coerceAtMost(width - tw - 2 * pad).coerceAtLeast(0f)
                canvas.drawRoundRect(RectF(left, top, left + tw + 2 * pad, top + th + 2 * pad), 8f * density, 8f * density, tagBg)
                canvas.drawText(label, left + pad, top + pad + th * 0.85f, tagText)
            }
        }
    }

    private fun lerp(a: Float, b: Float, t: Float) = a + (b - a) * t
}
