package io.github.johnrocky.hfmodels.samples.dexter

import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.nio.channels.FileChannel
import org.json.JSONObject

/** tables.safetensors, memory-mapped: the token embedding table and the small head weights. */
class Tables(file: File) : AutoCloseable {
  private val raf = RandomAccessFile(file, "r")
  private val shapes = HashMap<String, IntArray>()
  private val offsets = HashMap<String, Long>()
  private val start: Long

  init {
    val head = ByteArray(8).also { raf.readFully(it) }
    val n = java.nio.ByteBuffer.wrap(head).order(ByteOrder.LITTLE_ENDIAN).long
    val json = ByteArray(n.toInt()).also { raf.readFully(it) }
    start = 8 + n
    val root = JSONObject(String(json, Charsets.UTF_8))
    for (k in root.keys()) {
      if (k == "__metadata__") continue
      val t = root.getJSONObject(k)
      require(t.getString("dtype") == "F32") { "$k is not F32" }
      val s = t.getJSONArray("shape")
      shapes[k] = IntArray(s.length()) { s.getInt(it) }
      offsets[k] = t.getJSONArray("data_offsets").getLong(0)
    }
  }

  fun shape(name: String) = shapes[name] ?: error("missing $name")

  /** [count] floats of [name] from float index [from]. */
  fun read(name: String, from: Long = 0, count: Int = shape(name).fold(1) { a, b -> a * b }): FloatArray {
    val buf = raf.channel.map(FileChannel.MapMode.READ_ONLY, start + offsets.getValue(name) + from * 4, count * 4L)
    val out = FloatArray(count)
    buf.order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(out)
    return out
  }

  /** Embedding rows for [ids], 1024 floats each. */
  fun embed(ids: IntArray): FloatArray {
    val out = FloatArray(ids.size * 1024)
    for ((i, id) in ids.withIndex()) System.arraycopy(read("embed", id * 1024L, 1024), 0, out, i * 1024, 1024)
    return out
  }

  override fun close() = raf.close()
}

/** A linear layer from the tables: y = x W^T + b. */
class Linear(t: Tables, name: String) {
  val out: Int = t.shape("heads.$name.weight")[0]
  val inp: Int = t.shape("heads.$name.weight")[1]
  private val w = t.read("heads.$name.weight")
  private val b = t.read("heads.$name.bias")
  fun apply(x: FloatArray, off: Int = 0): FloatArray = FloatArray(out) { o ->
    var s = 0f
    val base = o * inp
    for (i in 0 until inp) s += x[off + i] * w[base + i]
    s + b[o]
  }
}
