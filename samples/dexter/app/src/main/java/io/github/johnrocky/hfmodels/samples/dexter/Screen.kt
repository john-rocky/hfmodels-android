package io.github.johnrocky.hfmodels.samples.dexter

/** An RGB picture as bytes, row by row: what the model's image steps read. */
class Rgb(val width: Int, val height: Int, val data: ByteArray) {
  init { require(data.size == width * height * 3) }
  fun at(x: Int, y: Int, c: Int) = data[(y * width + x) * 3 + c].toInt() and 0xff

  fun crop(x: Int, y: Int, w: Int, h: Int): Rgb {
    val out = ByteArray(w * h * 3)
    for (r in 0 until h) System.arraycopy(data, ((y + r) * width + x) * 3, out, r * w * 3, w * 3)
    return Rgb(w, h, out)
  }

  /** Separable antialiased bilinear resize with integer coefficients, as run_dexter.py's resize(). */
  fun resize(newWidth: Int, newHeight: Int): Rgb {
    val horizontal = pass(width, height, newWidth, true)
    return horizontal.pass(horizontal.height, horizontal.width, newHeight, false)
  }

  // along = the axis being resized (columns when horizontal), across = the other axis.
  private fun pass(along: Int, across: Int, n: Int, horizontal: Boolean): Rgb {
    val scale = along.toDouble() / n
    val radius = maxOf(1.0, scale)
    val start = IntArray(n); val end = IntArray(n)
    val center = DoubleArray(n) { scale * (it + 0.5) }
    for (i in 0 until n) {
      start[i] = maxOf((center[i] - radius + 0.5).toInt(), 0)
      end[i] = minOf((center[i] + radius + 0.5).toInt(), along)
    }
    var taps = 0
    for (i in 0 until n) taps = maxOf(taps, end[i] - start[i])
    val w = Array(n) { DoubleArray(taps) }
    var maxW = 0.0
    for (i in 0 until n) {
      var sum = 0.0
      for (j in 0 until taps) {
        val idx = start[i] + j
        val v = if (idx >= end[i]) 0.0 else maxOf(1 - Math.abs((idx - center[i] + 0.5) * (1 / radius)), 0.0)
        w[i][j] = v; sum += v
      }
      for (j in 0 until taps) { w[i][j] /= sum; maxW = maxOf(maxW, w[i][j]) }
    }
    // numpy computes w / w.sum(1) and the bit count over the whole table.
    var bits = 0
    while (bits < 23 && (0.5 + maxW * (1L shl (bits + 1))).toLong() < 32768) bits++
    val coeff = Array(n) { i -> IntArray(taps) { j -> (w[i][j] * (1L shl bits) + 0.5).toInt() } }
    val outW = if (horizontal) n else width
    val outH = if (horizontal) height else n
    val out = ByteArray(outW * outH * 3)
    for (a in 0 until across) for (i in 0 until n) for (c in 0 until 3) {
      var acc = 1 shl (bits - 1)
      for (j in 0 until taps) {
        val idx = (start[i] + j).coerceIn(0, along - 1)
        acc += (if (horizontal) at(idx, a, c) else at(a, idx, c)) * coeff[i][j]
      }
      val v = (acc shr bits).coerceIn(0, 255)
      val (x, y) = if (horizontal) i to a else a to i
      out[(y * outW + x) * 3 + c] = v.toByte()
    }
    return Rgb(outW, outH, out)
  }
}

/** Two pictures of the same size as the model's patch rows: (rows, 1536) floats, normalized to [-1, 1]. */
fun patchify(a: Rgb, b: Rgb): FloatArray {
  require(a.width == b.width && a.height == b.height && a.width % 32 == 0 && a.height % 32 == 0)
  val bh = a.height / 32; val bw = a.width / 32
  val out = FloatArray(bh * bw * 4 * 1536)
  var o = 0
  val pics = arrayOf(a, b)
  for (r in 0 until bh) for (q in 0 until bw) for (i2 in 0 until 2) for (j2 in 0 until 2)
    for (c in 0 until 3) for (t in 0 until 2) for (py in 0 until 16) for (px in 0 until 16) {
      val y = r * 32 + i2 * 16 + py
      val x = q * 32 + j2 * 16 + px
      out[o++] = (pics[t].at(x, y, c) / 255f - 0.5f) / 0.5f
    }
  return out
}
