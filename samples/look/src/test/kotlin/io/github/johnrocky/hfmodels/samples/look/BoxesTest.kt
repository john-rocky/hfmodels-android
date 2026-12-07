package io.github.johnrocky.hfmodels.samples.look

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Answers as the models gave them on Linux (litert-lm 0.20.0, CPU), samples/look/specs files. */
class BoxesTest {
    @Test fun fractionsFrom450m() {
        val b = Boxes.parse("""[{"label": "keys", "bbox": [0.09, 0.86, 0.38, 0.99]}]""")
        assertEquals(listOf(Box("keys", 0.09f, 0.86f, 0.38f, 0.99f)), b)
    }

    @Test fun thousandthsAndBbox2dFrom3b() {
        val b = Boxes.parse("""[{"image_id": 0, "bbox_2d": [203, 417, 353, 573], "label": "where I should throw away a plastic bottle"}]""")
        assertEquals(1, b.size)
        assertEquals(0.203f, b[0].x1, 1e-6f); assertEquals(0.573f, b[0].y2, 1e-6f)
    }

    @Test fun cutOffRepeatsGiveOneBox() {
        val answer = "[" + List(40) { """{"label": "printer", "bbox": [0.2, 0.4, 0.4, 0.6]}""" }.joinToString(", ") + """, {"label": "prin"""
        assertEquals(listOf(Box("printer", 0.2f, 0.4f, 0.4f, 0.6f)), Boxes.parse(answer))
    }

    @Test fun notABoxGivesNone() {
        assertTrue(Boxes.parse("""[{"label": "the total amount paid", "bbox": ["7.24"}]""").isEmpty())
        assertTrue(Boxes.parse("No keys in this photo.").isEmpty())
    }

    @Test fun promptIsTheCardsPrompt() {
        assertEquals(
            "Detect all instances of: keys. Response must be a JSON array: [{\"label\": ..., \"bbox\": [x1, y1, x2, y2]}, ...]. Coordinates are normalized to [0,1].",
            Boxes.prompt("keys"),
        )
    }
}
