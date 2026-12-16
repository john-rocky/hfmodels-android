package io.github.johnrocky.hfmodels.samples.nemotronparse

import java.io.DataInputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.GZIPInputStream
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.Parameterized

@RunWith(Parameterized::class)
class PageParityTest(private val name: String) {
  companion object {
    @JvmStatic @Parameterized.Parameters(name = "{0}")
    fun pages() = listOf("rain-gauge", "table", "span", "small", "mixed")

    private val tokenizer by lazy { PageTokenizer(File(System.getProperty("parse.tokenizer"))) }
  }

  private fun resource(suffix: String) = checkNotNull(javaClass.getResourceAsStream("/pages/$name.$suffix"))
  private val reference = resource("json").bufferedReader().use { JSONObject(it.readText()) }
  private fun photo(): RgbPage {
    val stream = if (name == "rain-gauge" || name == "table")
      File(System.getProperty("parse.examples"), "$name.png").inputStream() else resource("png")
    return stream.use { checkNotNull(RgbPage.png(it)) }
  }

  @Test fun tensorBytes() {
    val tensor = photo().tensor()
    val bytes = ByteArray(64 * 1024)
    val actual = ByteBuffer.allocate(bytes.size).order(ByteOrder.LITTLE_ENDIAN)
    DataInputStream(GZIPInputStream(resource("f32.gz"))).use { expected ->
      var index = 0
      while (index < tensor.size) {
        val n = minOf(tensor.size - index, bytes.size / 4)
        actual.asFloatBuffer().put(tensor, index, n)
        expected.readFully(bytes, 0, n * 4)
        for (i in 0 until n * 4) {
          if (bytes[i] != actual.array()[i]) fail("$name differs at tensor byte ${index * 4 + i}")
        }
        index += n
      }
      assertEquals(-1, expected.read())
    }
    println("$name tensor_bytes=${tensor.size * 4} different_bytes=0")
  }

  @Test fun decodedUtf8() {
    val a = reference.getJSONArray("ids")
    val actual = tokenizer.decode(List(a.length()) { a.getInt(it) }).toByteArray(Charsets.UTF_8)
    assertArrayEquals(reference.getString("text").toByteArray(Charsets.UTF_8), actual)
    println("$name ids=${a.length()} decoded_utf8_bytes=${actual.size} different_bytes=0")
  }

  /** While the model writes, the blocks on screen are always the first blocks of the finished page. */
  @Test fun blocksWhileWriting() {
    val a = reference.getJSONArray("ids")
    val ids = List(a.length()) { a.getInt(it) }
    val geometry = photo().let { PageGeometry(it.width, it.height) }
    val finished = Layout.blocks(reference.getString("text"), geometry)
    var shown = 0
    for (n in 6..ids.size) {
      val now = Layout.blocks(tokenizer.decode(ids.take(n)), geometry)
      assertTrue("$name lost a block at token $n", now.size >= shown)
      assertEquals(finished.take(now.size), now)
      shown = now.size
    }
    assertEquals(finished.size, shown)
  }

  @Test fun orderedBlocks() {
    val photo = photo()
    val blocks = Layout.blocks(reference.getString("text"), PageGeometry(photo.width, photo.height))
    val expected = reference.getJSONArray("blocks")
    assertEquals(expected.length(), blocks.size)
    var maxError = 0.0
    for ((index, block) in blocks.withIndex()) {
      val e = expected.getJSONObject(index)
      assertEquals(e.getString("label"), block.label)
      assertEquals(e.getString("text"), block.text)
      for ((i, value) in block.box.withIndex()) {
        val target = e.getJSONArray("box").getDouble(i)
        assertEquals(target, value, 1.0)
        maxError = maxOf(maxError, kotlin.math.abs(target - value))
      }
    }
    println("$name ordered_blocks=${blocks.size} max_box_error_px=$maxError")
  }
}
