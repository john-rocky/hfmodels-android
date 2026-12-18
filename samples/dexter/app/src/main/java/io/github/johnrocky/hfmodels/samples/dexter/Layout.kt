package io.github.johnrocky.hfmodels.samples.dexter

import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.sin

const val SCREEN_W = 1920f
const val SCREEN_H = 1080f
const val LENGTH = 1139

/** What run_dexter.py's prepare() and Prefix.layout() build for one step, before the graphs run. */
class Layout(
  val segment: IntArray,
  val tokenIds: IntArray,
  val positions: Array<IntArray>, // 3 rows, one value per entry
  val imagePos: FloatArray, // (entries, 2)
  val imageSize: FloatArray, // (entries, 2)
  val promptLength: Int,
  val projected: FloatArray, // (60, 1024)
  val box: FloatArray,
)

/** The cursor history: 60 states of (x, y, 0, 0, 0) in [0, 1], here the cursor resting at one point. */
fun restingStates(x: Float, y: Float) = Array(60) { floatArrayOf(x, y, 0f, 0f, 0f) }

fun fovea(states: Array<FloatArray>): Pair<IntArray, FloatArray> {
  val last = states[59]
  val ox = (Math.rint((last[0] * SCREEN_W).toDouble()).toFloat() - 112f).coerceIn(0f, SCREEN_W - 224f).toInt()
  val oy = (Math.rint((last[1] * SCREEN_H).toDouble()).toFloat() - 112f).coerceIn(0f, SCREEN_H - 224f).toInt()
  return intArrayOf(ox, oy) to floatArrayOf(ox / SCREEN_W, oy / SCREEN_H, 224f / SCREEN_W, 224f / SCREEN_H)
}

fun layout(bpe: Bpe, stateProj: Linear, states: Array<FloatArray>, instruction: String, box: FloatArray): Layout {
  val norm = Array(60) { j -> FloatArray(5) { (states[j][it] - 0.5f) / 0.5f } }
  val xy = Array(60) { j -> floatArrayOf((norm[j][0] + 1) / 2, (norm[j][1] + 1) / 2) }
  for (j in 0 until 60) {
    norm[j][0] = (xy[j][0] * SCREEN_W - 650.0169387569567f) / 296.3851072094528f
    norm[j][1] = (xy[j][1] * SCREEN_H - 382.25309131441554f) / 296.3851072094528f
  }
  val ts = FloatArray(60) { it / 30f }.let { t -> val a = t.map { it - t[59] }; FloatArray(60) { a[it] - a[0] } }
  val prompt = "Device: pc. Screen: 1920x1080. Task: " + instruction.trim() + "\n"
  val ids = bpe.encode(prompt).toMutableList()
  val n = ids.size
  val seg = ArrayList<Int>(); val pos = Array(3) { ArrayList<Int>() }
  val ip = ArrayList<Float>(); val isz = ArrayList<Float>()
  var counter = 0

  fun add(k: Int, p: List<IntArray>, step: Int, pts: List<FloatArray>? = null) {
    for ((i, z) in p.withIndex()) {
      seg += k; for (a in 0 until 3) pos[a] += z[a]
      val g = pts?.get(i) ?: FloatArray(4)
      ip += g[0]; ip += g[1]; isz += g[2]; isz += g[3]
    }
    counter += step
  }
  fun sequential(k: Int, count: Int) = add(k, List(count) { val v = counter + it; intArrayOf(v, v, v) }, count)
  fun text(more: List<Int>) { ids += more; sequential(0, more.size) }

  sequential(0, n)
  text(listOf(248053))
  val base = counter
  fun linked(x: Float, y: Float): IntArray {
    val cx = min(floor(x.coerceIn(0f, 1f) * 30f).toInt(), 29)
    val cy = min(floor(y.coerceIn(0f, 1f) * 16f).toInt(), 15)
    return intArrayOf(base, base + cy, base + cx)
  }
  fun image(k: Int, h: Int, w: Int, b: FloatArray) {
    val sw = b[2] / w; val sh = b[3] / h
    val p = ArrayList<IntArray>(); val pts = ArrayList<FloatArray>()
    for (r in 0 until h) for (c in 0 until w) {
      val px = b[0] + (c + 0.5f) * sw; val py = b[1] + (r + 0.5f) * sh
      p += linked(px, py); pts += floatArrayOf(px, py, sw, sh)
    }
    add(k, p, maxOf(h, w), pts)
  }

  image(5, 16, 30, floatArrayOf(0f, 0f, 1f, 1f))
  text(listOf(248054, 248053))
  image(2, 21, 21, box)
  text(listOf(248054))
  for (j in 0 until 60) {
    if (Math.floorMod(59 - j - 2, 4) == 0) text(bpe.encode("<" + String.format(java.util.Locale.ROOT, "%.2f", ts[j]) + " seconds>").toList())
    add(1, listOf(linked(xy[j][0], xy[j][1])), 0)
  }
  sequential(4, 4)
  val projected = FloatArray(60 * 1024)
  for (j in 0 until 60) System.arraycopy(stateProj.apply(norm[j]), 0, projected, j * 1024, 1024)
  return Layout(seg.toIntArray(), ids.toIntArray(), Array(3) { pos[it].toIntArray() },
    ip.toFloatArray(), isz.toFloatArray(), n, projected, box)
}

/** The backbone's inputs: embeddings with the vision rows left at zero, cos, sin and the valid mask. */
class Inputs(val embeds: FloatArray, val cos: FloatArray, val sin: FloatArray, val valid: FloatArray, val frameAt: Int, val foveaAt: Int)

fun inputs(m: Layout, tables: Tables, headTokens: FloatArray, inv: FloatArray): Inputs {
  val len = m.segment.size
  val pad = LENGTH - len
  require(pad >= 0) { "The instruction is too long." }
  val x = FloatArray(LENGTH * 1024)
  val emb = tables.embed(m.tokenIds)
  var t0 = 0; var t1 = 0; var t4 = 0
  var frameAt = -1; var foveaAt = -1
  for (i in 0 until len) {
    val dst = (pad + i) * 1024
    when (m.segment[i]) {
      0 -> System.arraycopy(emb, (t0++) * 1024, x, dst, 1024)
      1 -> System.arraycopy(m.projected, (t1++) * 1024, x, dst, 1024)
      4 -> System.arraycopy(headTokens, (t4++) * 1024, x, dst, 1024)
      2 -> if (foveaAt < 0) foveaAt = pad + i
      5 -> if (frameAt < 0) frameAt = pad + i
    }
  }
  val owner = IntArray(32)
  for (f in 1 until 33 step 3) owner[f] = 1
  for (f in 2 until 30 step 3) owner[f] = 2
  val c = FloatArray(LENGTH * 32); val s = FloatArray(LENGTH * 32)
  for (t in 0 until LENGTH) for (f in 0 until 32) {
    val th = if (t < pad) 0f else m.positions[owner[f]][t - pad].toFloat() * inv[f]
    c[t * 32 + f] = cos(th); s[t * 32 + f] = sin(th)
  }
  val valid = FloatArray(LENGTH) { if (it >= pad) 1f else 0f }
  return Inputs(x, c, s, valid, frameAt, foveaAt)
}
