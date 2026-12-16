package io.github.johnrocky.hfmodels.samples.unlimitedocr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class CleanTextTest {
  private fun fixture(name: String) = checkNotNull(javaClass.getResource("/ocr/$name")).readText()

  @Test
  fun stripsV2BlockHeaders() {
    val text = CleanText.of(fixture("closed_w1.txt"))
    assertEquals("CLOSED", text.lines().first())
    assertFalse(text.contains("<") || text.contains("["))
    assertEquals("Enforcement Division", text.lines().last())
  }

  @Test
  fun stripsV1DetectionHeaders() {
    val text = CleanText.of(fixture("Unlimited-OCR_png_1.txt"))
    assertEquals("Regional Water Quality Survey 2025", text.lines().first())
    assertFalse(text.contains("<|det|>") || text.contains("[86, 63"))
  }

  @Test
  fun hidesUnfinishedHeadersWhileStreaming() {
    assertEquals("CLOSED", CleanText.of("<PAGE><BLOCK>title<LEVEL1>[362, 201, 643, 278]<FORK>CLOSED\n<BLOCK>title<LEV"))
    assertEquals("Survey", CleanText.of("<|det|>title [86, 63, 753, 91]<|/det|>Survey\n<|det|>text [84, 1"))
    assertEquals("", CleanText.of("<|det|>title [86, 63"))
  }

  @Test
  fun putsEachTableRowOnItsOwnLine() {
    val table = "<PAGE><BLOCK>table[1, 2, 3, 4]<FORK><table><tr><th>Item</th><th>Qty</th></tr><tr><td>Desk lamp</td><td>6</td></tr></table>"
    assertEquals("Item | Qty\nDesk lamp | 6", CleanText.of(table))
    // A row cut anywhere while it streams shows no broken tag.
    for (end in table.indexOf("<FORK>") + 6..table.length) {
      assertFalse(CleanText.of(table.substring(0, end)).contains("<"))
    }
  }
}
