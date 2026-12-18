package io.github.johnrocky.hfmodels.samples.dexter

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertArrayEquals
import org.junit.Test

/** resize() and patchify() against the model page's run_dexter.py on random pictures (bytes in src/test/resources). */
class ScreenTest {
  private fun bytes(name: String) = File(System.getProperty("dexter.fixtures"), name).readBytes()

  @Test fun resizeMatchesTheReferenceBitForBit() {
    val src = Rgb(64, 48, bytes("src.rgb"))
    for ((w, h) in listOf(30 to 20, 100 to 70, 64 to 48)) {
      assertArrayEquals("${w}x$h", bytes("r_${w}x$h.rgb"), src.resize(w, h).data)
    }
  }

  @Test fun patchesMatchTheReference() {
    val got = patchify(Rgb(96, 64, bytes("pa.rgb")), Rgb(96, 64, bytes("pb.rgb")))
    val raw = ByteBuffer.wrap(bytes("patch.f32")).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
    val want = FloatArray(raw.remaining()).also { raw.get(it) }
    assertArrayEquals(want, got, 0f)
  }
}
