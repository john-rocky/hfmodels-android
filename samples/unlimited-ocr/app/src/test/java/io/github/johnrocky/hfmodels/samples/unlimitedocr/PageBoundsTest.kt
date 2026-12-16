package io.github.johnrocky.hfmodels.samples.unlimitedocr

import org.junit.Assert.assertEquals
import org.junit.Test

class PageBoundsTest {
  @Test
  fun scalesCoordinatesSeparatelyAndIncludesThePageOrigin() {
    val page = DisplayBounds(42f, 17f, 342f, 217f)
    val box = LayoutBox("title", 0, 333, 666, 999).onPage(page)
    assertBounds(DisplayBounds(42f, 83.66667f, 242f, 217f), box)
  }

  @Test
  fun usesTheCroppedPortraitPageWidthAndAspectRatio() {
    val padded = PagePad.pad(Rgb(124, 175, ByteArray(124 * 175 * 3)))
    assertEquals(PagePixelBounds(149, 0, 726, 1024), padded.bounds)
    val page = padded.bounds.atWidth(363f, 40f)
    assertBounds(DisplayBounds(40f, 0f, 403f, 512f), page)
    assertBounds(page, LayoutBox("page", 0, 0, 999, 999).onPage(page))
  }

  @Test
  fun usesTheCroppedLandscapePageAtFullWidth() {
    val padded = PagePad.pad(Rgb(3, 2, ByteArray(3 * 2 * 3)))
    assertEquals(PagePixelBounds(0, 170, 1024, 683), padded.bounds)
    val page = padded.bounds.atWidth(512f)
    assertBounds(DisplayBounds(0f, 0f, 512f, 341.5f), page)
  }

  private fun assertBounds(expected: DisplayBounds, actual: DisplayBounds) {
    assertEquals(expected.left, actual.left, 0.001f)
    assertEquals(expected.top, actual.top, 0.001f)
    assertEquals(expected.right, actual.right, 0.001f)
    assertEquals(expected.bottom, actual.bottom, 0.001f)
  }
}
