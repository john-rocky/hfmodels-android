package io.github.johnrocky.hfmodels.samples.dexter

import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.sqrt

val ACTIONS = listOf("up", "hold", "click", "double_click", "right_click", "scroll_up", "scroll_down")
val STATUSES = listOf("in_progress", "complete", "impossible")

/** One prediction in screenshot pixels. */
data class Step(val x: Float, val y: Float, val action: String, val status: String)

class Heads(t: Tables) {
  private val status = Linear(t, "task_status_head.projection")
  private val gesture = Linear(t, "step_expert.projection")
  private val key = Linear(t, "pointer_head.key")
  private val query = Linear(t, "pointer_head.query")
  private val promptQuery = Linear(t, "pointer_head.prompt_query")

  private fun norm(x: FloatArray, off: Int, n: Int): FloatArray {
    var mean = 0f
    for (i in 0 until n) mean += x[off + i]
    mean /= n
    val y = FloatArray(n) { x[off + it] - mean }
    var sq = 0f
    for (v in y) sq += v * v
    val d = sqrt(sq / n + 1e-5f)
    for (i in 0 until n) y[i] /= d
    return y
  }

  /** run_dexter.py's heads() and finish(): [hidden] is the backbone output, (1139, 1024). */
  fun predict(hidden: FloatArray, m: Layout, width: Int, height: Int): Step {
    for (v in hidden) check(v.isFinite()) { "The model returned an invalid state." }
    val len = m.segment.size
    val row = { i: Int -> (LENGTH - len + i) * 1024 }
    val tail = FloatArray(2048); System.arraycopy(hidden, row(len - 4), tail, 0, 2048)
    val action = FloatArray(2048); System.arraycopy(hidden, row(len - 2), action, 0, 2048)
    val st = status.apply(tail)
    val ge = gesture.apply(action)
    val image = (0 until len).filter { m.segment[it] == 2 || m.segment[it] == 5 }
    val crop = BooleanArray(image.size) { m.segment[image[it]] == 2 }
    val px = FloatArray(image.size) { m.imagePos[image[it] * 2] }
    val py = FloatArray(image.size) { m.imagePos[image[it] * 2 + 1] }
    val sx = FloatArray(image.size) { m.imageSize[image[it] * 2] }
    val sy = FloatArray(image.size) { m.imageSize[image[it] * 2 + 1] }
    val keys = Array(image.size) { k ->
      val h = norm(hidden, row(image[k]), 1024)
      key.apply(h + floatArrayOf(px[k], py[k]))
    }
    val queries = ArrayList<FloatArray>()
    queries += query.apply(norm(action, 0, 2048))
    for (i in 0 until m.promptLength) queries += promptQuery.apply(norm(hidden, row(i), 1024))
    val heat = FloatArray(image.size) { k ->
      val sc = FloatArray(queries.size) { q -> var s = 0f; for (d in 0 until 256) s += queries[q][d] * keys[k][d]; s / 16f }
      val peak = sc.max()
      var sum = 0f
      for (v in sc) sum += exp(v - peak)
      peak + ln(sum)
    }
    fun best(mask: BooleanArray): Int { var b = -1; for (k in mask.indices) if (mask[k] && (b < 0 || heat[k] > heat[b])) b = k; return b }
    fun near(j: Int) = BooleanArray(image.size) { Math.abs(px[it] - px[j]) <= 1.5f * sx[j] && Math.abs(py[it] - py[j]) <= 1.5f * sy[j] }
    var j = best(BooleanArray(image.size) { !crop[it] })
    var minX = Float.POSITIVE_INFINITY; var minY = Float.POSITIVE_INFINITY; var maxX = Float.NEGATIVE_INFINITY; var maxY = Float.NEGATIVE_INFINITY
    for (k in image.indices) if (crop[k]) {
      minX = minOf(minX, px[k] - sx[k] / 2); minY = minOf(minY, py[k] - sy[k] / 2)
      maxX = maxOf(maxX, px[k] + sx[k] / 2); maxY = maxOf(maxY, py[k] + sy[k] / 2)
    }
    val covered = px[j] >= minX && py[j] >= minY && px[j] < maxX && py[j] < maxY
    val nj = near(j)
    val local = BooleanArray(image.size) { crop[it] && nj[it] }
    val use = if (covered && local.any { it }) local else BooleanArray(image.size) { !crop[it] }
    j = best(use)
    val nj2 = near(j)
    for (k in image.indices) use[k] = use[k] && nj2[k] && sx[k] == sx[j] && sy[k] == sy[j]
    var wsum = 0f; var x = 0f; var y = 0f
    for (k in image.indices) if (use[k]) { val w = exp(heat[k] - heat[j]); wsum += w; x += w * px[k]; y += w * py[k] }
    val fx = (x / wsum).coerceIn(0f, 1f) * SCREEN_W * width / SCREEN_W
    val fy = (y / wsum).coerceIn(0f, 1f) * SCREEN_H * height / SCREEN_H
    check(fx.isFinite() && fy.isFinite()) { "The model returned an invalid point." }
    return Step(fx, fy, ACTIONS[ge.indices.maxBy { ge[it] }], STATUSES[st.indices.maxBy { st[it] }])
  }
}
