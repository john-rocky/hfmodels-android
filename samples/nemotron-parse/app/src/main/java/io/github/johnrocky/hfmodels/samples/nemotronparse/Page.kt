package io.github.johnrocky.hfmodels.samples.nemotronparse

import ar.com.hjg.pngj.ImageLineInt
import ar.com.hjg.pngj.PngReader
import java.io.InputStream
import kotlin.math.abs
import kotlin.math.max

data class RgbPage(val width: Int, val height: Int, val argb: IntArray) {
  init { require(width > 0 && height > 0 && width.toLong() * height == argb.size.toLong()) }

  companion object {
    /** Read RGB samples directly, without applying display gamma or premultiplying alpha. */
    fun png(input: InputStream): RgbPage? {
      val reader = PngReader(input)
      try {
        val info = reader.imgInfo
        if (info.indexed || info.bitDepth != 8 || reader.interlaced) return null
        val pixels = IntArray(Math.multiplyExact(info.rows, info.cols))
        for (y in 0 until info.rows) {
          val row = (reader.readRow() as ImageLineInt).scanline
          var i = 0
          for (x in 0 until info.cols) {
            val r = row[i]
            val g = if (info.greyscale) r else row[i + 1]
            val b = if (info.greyscale) r else row[i + 2]
            pixels[y * info.cols + x] = -0x1000000 or (r shl 16) or (g shl 8) or b
            i += info.channels
          }
        }
        reader.end()
        return RgbPage(info.cols, info.rows, pixels)
      } finally { reader.close() }
    }
  }
}

const val WIDTH = 1664
const val HEIGHT = 2048

class PageGeometry(val photoWidth: Int, val photoHeight: Int) {
  val width: Int
  val height: Int
  val left: Int
  val top: Int
  init {
    val aspect = photoWidth.toDouble() / photoHeight
    var w = photoWidth
    var h = photoHeight
    if (h > HEIGHT) { h = HEIGHT; w = (h * aspect).toInt() }
    if (w > WIDTH) { w = WIDTH; h = (w / aspect).toInt() }
    require(w > 0 && h > 0) { "Page is too narrow or too wide" }
    width = w
    height = h
    left = (WIDTH - w) / 2
    top = (HEIGHT - h) / 2
  }

  fun photoX(x: Double) = ((x * WIDTH - left) * photoWidth / width).coerceIn(0.0, photoWidth.toDouble())
  fun photoY(y: Double) = ((y * HEIGHT - top) * photoHeight / height).coerceIn(0.0, photoHeight.toDouble())
}

private data class Filter(val start: Int, val weights: IntArray)

/** Pillow's widened bilinear kernel and 22-bit integer coefficients for 8-bit images. */
private fun filters(source: Int, target: Int): List<Filter> {
  val scale = source.toDouble() / target
  val support = max(scale, 1.0)
  return List(target) { d ->
    val center = (d + 0.5) * scale
    val start = (center - support + 0.5).toInt().coerceAtLeast(0)
    val end = (center + support + 0.5).toInt().coerceAtMost(source)
    val weights = DoubleArray(end - start) { i ->
      max(0.0, 1.0 - abs((start + i - center + 0.5) * (1.0 / support)))
    }
    val sum = weights.sum()
    Filter(start, IntArray(weights.size) { (weights[it] / sum * (1 shl 22) + 0.5).toInt() })
  }
}

private fun resample(pixels: IntArray, offset: Int, stride: Int, weights: IntArray): Int {
  var r = 1 shl 21
  var g = r
  var b = r
  var pos = offset
  for (weight in weights) {
    val p = pixels[pos]
    r += ((p ushr 16) and 255) * weight
    g += ((p ushr 8) and 255) * weight
    b += (p and 255) * weight
    pos += stride
  }
  return -0x1000000 or ((r ushr 22).coerceAtMost(255) shl 16) or
    ((g ushr 22).coerceAtMost(255) shl 8) or (b ushr 22).coerceAtMost(255)
}

fun RgbPage.tensor(): FloatArray {
  val geometry = PageGeometry(width, height)
  val w = geometry.width
  val h = geometry.height
  val intermediate = if (w == width) argb else {
    val filter = filters(width, w)
    IntArray(w * height) { i ->
      val f = filter[i % w]
      resample(argb, (i / w) * width + f.start, 1, f.weights)
    }
  }
  val vertical = if (h == height) null else filters(height, h)
  val means = floatArrayOf(0.48145466f, 0.4578275f, 0.40821073f)
  val std = floatArrayOf(0.26862954f, 0.26130258f, 0.27577711f)
  val levels = Array(3) { c -> FloatArray(256) { (it / 255f - means[c]) / std[c] } }
  val plane = HEIGHT * WIDTH
  val tensor = FloatArray(3 * plane)
  for (c in 0 until 3) tensor.fill(levels[c][255], c * plane, (c + 1) * plane)
  for (y in 0 until h) {
    val f = vertical?.get(y)
    var dest = (y + geometry.top) * WIDTH + geometry.left
    for (x in 0 until w) {
      val p = if (f == null) intermediate[y * w + x] else
        resample(intermediate, f.start * w + x, w, f.weights)
      tensor[dest] = levels[0][(p ushr 16) and 255]
      tensor[dest + plane] = levels[1][(p ushr 8) and 255]
      tensor[dest + 2 * plane] = levels[2][p and 255]
      dest++
    }
  }
  return tensor
}
