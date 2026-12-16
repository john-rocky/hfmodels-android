package io.github.johnrocky.hfmodels.samples.nemotronparse

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

internal fun pageFixture(name: String): JSONObject {
  val file = checkNotNull(ReadingOrderTest::class.java.getResource("/pages/$name.json"))
  return JSONObject(file.readText())
}

internal val harborRows = listOf(
  listOf("Station", "Depth (m)", "Boats"),
  listOf("Pier A", "12", "4"),
  listOf("West bank", "8", "3"),
  listOf("North dock", "15", "5")
)

class ReadingOrderTest {
  private fun blocks(name: String): List<Block> {
    val fixture = pageFixture(name)
    val geometry = if (name == "rain-gauge") PageGeometry(1344, 1728) else PageGeometry(1664, 2048)
    return Layout.blocks(fixture.getString("text"), geometry)
  }

  @Test fun rainGaugeShowsTitleAndLineBreak() {
    val blocks = blocks("rain-gauge")
    assertEquals(listOf("Title", "Text"), blocks.map { it.label })
    assertEquals(listOf("Rain gauge log", "We set the gauge on the garden wall.\nThe blue mark shows the water level at noon."),
      blocks.map { ReadingOrder.text(it.text) })
    assertEquals("The gauge is blue.", ReadingOrder.text("The gauge is **blue**."))
    assertTrue(blocks[0].text.startsWith("# "))
    assertTrue(blocks[1].text.contains("<br>"))
  }

  @Test fun harborTableHasFourRowsAndBoldHeaderCells() {
    val blocks = blocks("table")
    assertEquals(listOf("Section-header", "Table"), blocks.map { it.label })
    assertEquals("Harbor survey", ReadingOrder.text(blocks[0].text))
    val rows = requireNotNull(ReadingOrder.table(blocks[1].text))
    assertEquals(harborRows, rows.map { row -> row.map { it.text } })
    assertTrue(rows.first().all { it.bold })
    assertFalse(rows.drop(1).flatten().any { it.bold })
  }

  @Test fun smallPageKeepsTheLongParagraphsInTheirCells() {
    val block = blocks("small").single()
    assertEquals("Table", block.label)
    val rows = requireNotNull(ReadingOrder.table(block.text))
    assertEquals(listOf(
      listOf("West meadow", "East meadow"),
      listOf("We marked six sample plots by the stream. The first three were shaded until noon. Fine grass grew between the stones. Each stake was measured twice.",
        "The path rises along the eastern bank. Water pooled near the old footbridge. New willow shoots covered the slope. A narrow ditch carried the runoff."),
      listOf("The next visit is due in late April. Bring fresh tags and the field notebook.",
        "Record the depth at the red marker. Return the ruler to the pump shed.")
    ), rows.map { row -> row.map { it.text } })
  }

  @Test fun spannedHeadingAndEscapedAmpersandKeepTheirColumns() {
    val table = blocks("span").last()
    val header = requireNotNull(ReadingOrder.table(table.text)).first()
    assertEquals(listOf("Site", "Water level (m)"), header.map { it.text })
    assertEquals(listOf(1, 2), header.map { it.columns })
    val row = requireNotNull(ReadingOrder.table("""\begin{tabular}{cc}Oil \& gas & 5\\\end{tabular}""")).single()
    assertEquals(listOf("Oil & gas", "5"), row.map { it.text })
    val price = requireNotNull(ReadingOrder.table("""\begin{tabular}{cc}Lamp \#2 & \$35.00\\\end{tabular}""")).single()
    assertEquals(listOf("Lamp #2", "\$35.00"), price.map { it.text })
  }
}
