package io.github.johnrocky.hfmodels.mediapipe

import kotlin.math.PI
import kotlin.math.sin
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.Parameterized

@RunWith(Parameterized::class)
class PhraseCutterTest(private val windowMs: Int) {
    companion object {
        @JvmStatic @Parameterized.Parameters(name = "{0} ms")
        fun windows() = listOf(5_000, 8_000)
    }

    private val cutter = PhraseCutter(windowMs)
    private fun tone(seconds: Double, level: Float = 0.2f) =
        FloatArray((seconds * 16_000).toInt()) { (level * sin(2 * PI * 200 * it / 16_000)).toFloat() }
    private fun silence(seconds: Double) = FloatArray((seconds * 16_000).toInt())
    private fun PhraseCutter.feed(audio: FloatArray, chunk: Int) =
        audio.toList().chunked(chunk).flatMap { add(it.toFloatArray()) }
    private fun seconds(phrases: List<FloatArray>) = phrases.map { it.size / 16_000.0 }

    @Test fun silenceIsNeverAPhrase() {
        assertTrue(cutter.add(silence(20.0)).isEmpty())
        assertNull(cutter.open())
    }

    @Test fun aPauseEndsThePhraseInItsMiddle() {
        val phrases = cutter.add(tone(2.5) + silence(1.0) + tone(1.0))
        assertEquals(listOf(2.8), seconds(phrases))
        assertEquals(1.26, cutter.open()!!.size / 16_000.0, 0.001) // a little of the silence stays in front
    }

    @Test fun aShortUtteranceWaitsForItsPause() {
        assertTrue(cutter.add(tone(0.5)).isEmpty())
        assertEquals(0.5, cutter.open()!!.size / 16_000.0, 0.001)
        assertEquals(1, cutter.add(silence(3.0)).size)
        assertNull(cutter.open())
    }

    @Test fun speechWithoutAPauseIsCutAtTheQuietestPlace() {
        val before = windowMs / 1000.0 - 2.0
        val audio = tone(before) + tone(0.2, 0.05f) + tone(1.6)
        assertEquals((windowMs - 200) * 16, audio.size)
        assertTrue(cutter.add(audio.copyOf(audio.size - 1)).isEmpty())
        assertEquals(audio.size - 1, cutter.open()!!.size)
        val phrases = cutter.add(floatArrayOf(audio.last()))
        assertEquals(before + 0.1, seconds(phrases).single(), 0.08)
    }

    @Test fun nothingIsLostAndEveryPhraseFitsTheWindow() {
        val audio = tone(23.0)
        val phrases = cutter.add(audio) + listOfNotNull(cutter.open())
        assertArrayEquals(audio, phrases.reduce { a, b -> a + b }, 0f)
        assertTrue(seconds(phrases).all { it <= (windowMs - 200) / 1000.0 })
    }

    @Test fun theCutsDoNotDependOnTheChunkSize() {
        val audio = tone(2.3) + silence(0.8) + tone(9.0) + silence(2.0) + tone(0.7) + silence(0.3)
        val whole = cutter.add(audio).map { it.size }
        for (chunk in listOf(160, 1600, 777)) assertEquals(whole, PhraseCutter(windowMs).feed(audio, chunk).map { it.size })
    }
}
