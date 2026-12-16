package io.github.johnrocky.hfmodels.samples.nemotronparse

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import org.junit.Assert.assertEquals
import org.junit.Test

class ResizeTest {
  @Test fun downsampleAndPad() {
    val w = 2111
    val h = 2351
    val page = RgbPage(w, h, IntArray(w * h) { i ->
      val x = i % w
      val y = i / w
      fun level(c: Int) = (x * (7 + 3 * c) + y * (13 + c) + (x * y) % 251) and 255
      (level(0) shl 16) or (level(1) shl 8) or level(2)
    })
    val tensor = page.tensor()
    val bytes = ByteBuffer.allocate(tensor.size * 4).order(ByteOrder.LITTLE_ENDIAN)
    bytes.asFloatBuffer().put(tensor)
    val hash = MessageDigest.getInstance("SHA-256").digest(bytes.array()).joinToString("") { "%02x".format(it) }
    assertEquals(javaClass.getResource("/resize.sha256")!!.readText().trim(), hash)
    println("resize_input=2111x2351 tensor_sha256=$hash")
  }
}
