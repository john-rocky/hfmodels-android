package io.github.johnrocky.hfmodels.samples.unlimitedocr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LayoutBoxesTest {
  private val pageReads = listOf(
    "Unlimited-OCR_png_1", "Unlimited-OCR_png_2", "Unlimited-OCR_jpeg_1", "Unlimited-OCR_jpeg_2",
    "Unlimited-OCR-2_png_1", "Unlimited-OCR-2_png_2", "Unlimited-OCR-2_jpeg_1", "Unlimited-OCR-2_jpeg_2",
    "Unlimited-OCR_jpeg_3_after_cancel",
  )

  @Test
  fun parsesAllOriginalModelReads() {
    val png = listOf(
      LayoutBox("title", 86, 63, 753, 91),
      LayoutBox("text", 84, 113, 907, 220),
      LayoutBox("text", 84, 235, 907, 298),
      LayoutBox("text", 84, 312, 867, 373),
    )
    val jpeg = listOf(png[0], png[1], png[2].copy(right = 909), png[3].copy(right = 869))
    assertFixtures(png, "Unlimited-OCR_png_1", "Unlimited-OCR_png_2")
    assertFixtures(jpeg, "Unlimited-OCR_jpeg_1", "Unlimited-OCR_jpeg_2", "Unlimited-OCR_jpeg_3_after_cancel")
  }

  @Test
  fun parsesAllSecondModelReadsIncludingPageMarker() {
    val png = listOf(
      LayoutBox("title", 86, 64, 753, 90),
      LayoutBox("text", 83, 114, 909, 221),
      LayoutBox("text", 84, 236, 909, 298),
      LayoutBox("text", 84, 313, 869, 374),
    )
    val jpeg = listOf(png[0], png[1].copy(right = 908), png[2].copy(bottom = 299), png[3])
    assertFixtures(png, "Unlimited-OCR-2_png_1", "Unlimited-OCR-2_png_2")
    assertFixtures(jpeg, "Unlimited-OCR-2_jpeg_1", "Unlimited-OCR-2_jpeg_2")
  }

  @Test
  fun labelsStayClearOfAllRecognizedBlocks() {
    for (name in pageReads) {
      val boxes = LayoutBoxes.parse(fixture(name)).sortedBy(LayoutBox::top)
      assertEquals(name, 4, boxes.size)
      for (previewWidth in listOf(320f, 1080f)) {
        val page = PagePixelBounds(149, 0, 726, 1024).atWidth(previewWidth - 90f, 90f)
        val blocks = boxes.map { it.onPage(page) }
        val labels = LayoutBoxes.labelsInGutter(blocks, page, width = 60f, height = 45f, gap = 15f)
        assertEquals(name, blocks.size, labels.size)
        for ((index, label) in labels.withIndex()) {
          assertFalse("$name label $index overlaps the page", label.intersects(page))
          for ((other, block) in blocks.withIndex()) {
            assertFalse("$name label $index overlaps block $other", label.intersects(block))
          }
          for (earlier in labels.take(index)) {
            assertFalse("$name label $index overlaps an earlier label", label.intersects(earlier))
          }
        }
      }
    }
  }

  @Test
  fun leadersReachTheNearestBoxEdgeFromLabelsOutsideThePage() {
    for (name in pageReads) {
      val boxes = LayoutBoxes.parse(fixture(name)).sortedBy(LayoutBox::top)
      assertEquals(name, 4, boxes.size)
      // This page is 1240 by 1754, with a 100 px gutter on the Galaxy S26.
      for (previewWidth in listOf(320f, 1080f)) {
        val page = PagePixelBounds(0, 0, 1240, 1754).atWidth(previewWidth - 100f, 100f)
        val blocks = boxes.map { it.onPage(page) }
        val labels = LayoutBoxes.labelsInGutter(blocks, page, width = 70f, height = 56f, gap = 15f)
        assertEquals(name, blocks.size, labels.size)
        for ((index, label) in labels.withIndex()) {
          val description = "$name at ${previewWidth}px, label $index"
          val block = blocks[index]
          val line = LayoutBoxes.leaderLine(label, block)
          val midpoint = label.top + label.height / 2f
          assertTrue("$description meets the page", label.right < page.left)
          assertEquals("$description starts on the label's right edge", label.right, line.startX, 0f)
          assertEquals("$description starts at the edge midpoint", midpoint, line.startY, 0.01f)
          assertEquals("$description ends on the box's left edge", block.left, line.endX, 1f)
          assertTrue("$description ends within the box's vertical span", line.endY in block.top..block.bottom)
          // The gutter layout starts the label at or below the box top.
          assertEquals("$description reaches the nearest point", minOf(midpoint, block.bottom), line.endY, 0.01f)
        }
      }
    }
  }

  @Test
  fun ignoresEmptyAndMalformedLinesAndKeepsValidBoxes() {
    assertFixtures(emptyList(), "clean_v1", "clean_v2")
    val output = """
      <PAGE>
      some text <BLOCK>text[1,2,3,4]<FORK>
      <BLOCK>text[1,2,three,4]<FORK>
      <BLOCK>text[-1,2,3,4]<FORK>
      <BLOCK>text[1,2,1001,4]<FORK>
      <BLOCK>text[1,2,3,4]
      <BLOCK>text[3,4,1,2]<FORK>
      <BLOCK>text[1,2,1,4]<FORK>
      <|det|> [0,0,999,999]<|/det|>
      <|det|>table [0,0,999,999]<|/det|><table></table>
      <BLOCK>formula [10, 20, 80, 90]<FORK>\(x = 1\)
    """.trimIndent()
    assertEquals(
      listOf(LayoutBox("table", 0, 0, 999, 999), LayoutBox("formula", 10, 20, 80, 90)),
      LayoutBoxes.parse(output),
    )
  }

  private fun assertFixtures(expected: List<LayoutBox>, vararg names: String) {
    for (name in names) {
      assertEquals(name, expected, LayoutBoxes.parse(fixture(name)))
    }
  }

  private fun fixture(name: String) =
    checkNotNull(javaClass.getResourceAsStream("/ocr/$name.txt")).bufferedReader().use { it.readText() }
}
