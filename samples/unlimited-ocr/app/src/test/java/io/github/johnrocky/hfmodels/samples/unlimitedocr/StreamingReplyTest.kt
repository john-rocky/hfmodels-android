package io.github.johnrocky.hfmodels.samples.unlimitedocr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StreamingReplyTest {
  private fun fixture(name: String, folder: String = "ocr") =
    checkNotNull(javaClass.getResourceAsStream("/$folder/$name.txt")).bufferedReader().use { it.readText() }

  @Test
  fun recordedRepliesExposeEachBoxAtItsClosingBracketAndKeepEveryCharacter() {
    val names = listOf(
      "Unlimited-OCR_png_1", "Unlimited-OCR_png_2", "Unlimited-OCR_jpeg_1", "Unlimited-OCR_jpeg_2",
      "Unlimited-OCR-2_png_1", "Unlimited-OCR-2_png_2", "Unlimited-OCR-2_jpeg_1", "Unlimited-OCR-2_jpeg_2",
      "Unlimited-OCR_jpeg_3_after_cancel", "clean_v1", "clean_v2",
      "closed_w1", "duration_w1", "food_w1", "bulletin_w1",
    )
    for (name in names) {
      val raw = fixture(name)
      val expected = LayoutBoxes.parse(raw)
      // Locate each recorded delimiter independently, including ones split across two callbacks.
      val ends = Regex("""\](?=\h*(?:<FORK>|<\|/det\|>))""").findAll(raw).map { it.range.last + 1 }.toList()
      assertEquals(name, expected.size, ends.size)
      for (width in listOf(1, 2, 7, 31, raw.length.coerceAtLeast(1))) {
        val reply = StreamingReply()
        val seen = mutableListOf<LayoutBox>()
        var length = 0
        for (chunk in raw.chunked(width)) {
          seen += reply.append(chunk)
          length += chunk.length
          val where = "$name at $length (chunk size $width)"
          assertEquals(where, expected.take(ends.count { it <= length }), seen)
          assertEquals(where, raw.substring(0, length), reply.text)
        }
        assertEquals(name, raw, reply.text)
        assertEquals(name, expected, seen)
        assertEquals(name, expected, LayoutBoxes.parse(reply.text))
      }
    }
  }

  @Test
  fun closedAndDurationRecoverAllLabelsAndThePageEdge() {
    assertEquals(listOf(
      LayoutBox("title", 362, 201, 643, 278), LayoutBox("title", 242, 372, 411, 433),
      LayoutBox("image", 431, 322, 574, 492), LayoutBox("title", 592, 377, 756, 438),
      LayoutBox("title", 174, 531, 824, 607), LayoutBox("text", 146, 629, 855, 667),
      LayoutBox("text", 146, 689, 855, 727), LayoutBox("text", 349, 747, 814, 811),
    ), LayoutBoxes.parse(fixture("closed_w1")))
    assertEquals(listOf(
      LayoutBox("title", 50, 39, 964, 219), LayoutBox("image", 0, 0, 999, 999),
      LayoutBox("text", 243, 827, 762, 893), LayoutBox("text", 170, 926, 858, 988),
    ), LayoutBoxes.parse(fixture("duration_w1")))
  }

  @Test
  fun foodAndBulletinMatchTheExpectedBoxes() {
    for ((name, count) in listOf("food_w1" to 7, "bulletin_w1" to 27)) {
      val actual = LayoutBoxes.parse(fixture(name))
      assertEquals(count, actual.size)
      val rows = actual.map { "${it.label} ${it.left} ${it.top} ${it.right} ${it.bottom}" }
      assertEquals(name, fixture(name, "expected-boxes").lineSequence().filter { it.isNotEmpty() }.toList(), rows)
    }
  }

  @Test
  fun rejectsMalformedCoordinatesAndChecksTheClosingTagWhenFinished() {
    val reply = StreamingReply()
    val box = LayoutBox("title", 1, 2, 999, 999)
    assertTrue(reply.append("<PAGE><BLOCK>title<LEVEL12>[1,2,1000,1000").isEmpty())
    assertEquals(listOf(box), reply.append("]"))
    assertTrue(LayoutBoxes.parse(reply.text).isEmpty())
    assertTrue(reply.append("<FO").isEmpty())
    assertTrue(LayoutBoxes.parse(reply.text).isEmpty())
    reply.append("RK>\uD83D")
    reply.append("\uDCDD\r")
    assertTrue(reply.append("\n<|det|>text [0,0,1001,5]<|/det|>\r").isEmpty())
    assertTrue(reply.append("<BLOCK>title<LEVELx>[0,0,50,60]<FORK>\n").isEmpty())
    assertTrue(reply.append("<BLOCK>text[999,0,1000,60]<FORK>").isEmpty())
    assertEquals(listOf(box), LayoutBoxes.parse(reply.text))
    assertTrue(reply.text.contains("📝"))
  }
}
