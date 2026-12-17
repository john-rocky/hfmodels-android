package io.github.johnrocky.hfmodels.mediapipe

import kotlin.math.PI
import kotlin.math.sin
import org.junit.Assert.*
import org.junit.Test

class PhraseCutterTest {
    private fun tone(seconds: Double, level: Float = 0.2f) =
        FloatArray((seconds * 16_000).toInt()) { (level * sin(2 * PI * 200 * it / 16_000)).toFloat() }
    private fun silence(seconds: Double) = FloatArray((seconds * 16_000).toInt())
    private fun PhraseCutter.feed(audio: FloatArray, chunk: Int) =
        audio.toList().chunked(chunk).flatMap { add(it.toFloatArray()) }
    private fun seconds(phrases: List<FloatArray>) = phrases.map { it.size / 16_000.0 }

    @Test fun silenceIsNeverAPhrase() {
        val cutter = PhraseCutter()
        assertTrue(cutter.add(silence(20.0)).isEmpty())
        assertNull(cutter.open())
    }

    @Test fun aPauseEndsThePhraseInItsMiddle() {
        val cutter = PhraseCutter()
        val phrases = cutter.add(tone(2.5) + silence(1.0) + tone(1.0))
        assertEquals(listOf(2.8), seconds(phrases))
        assertEquals(1.26, cutter.open()!!.size / 16_000.0, 0.001) // a little of the silence stays in front
    }

    @Test fun aShortUtteranceWaitsForItsPause() {
        val cutter = PhraseCutter()
        assertTrue(cutter.add(tone(0.5)).isEmpty())
        assertEquals(0.5, cutter.open()!!.size / 16_000.0, 0.001)
        assertEquals(1, cutter.add(silence(3.0)).size)
        assertNull(cutter.open())
    }

    @Test fun speechWithoutAPauseIsCutAtTheQuietestPlace() {
        val cutter = PhraseCutter()
        val phrases = cutter.add(tone(3.0) + tone(0.2, 0.05f) + tone(3.0))
        assertEquals(3.1, seconds(phrases).single(), 0.08)
    }

    @Test fun nothingIsLostAndEveryPhraseFitsTheWindow() {
        val audio = tone(23.0)
        val cutter = PhraseCutter()
        val phrases = cutter.add(audio) + listOfNotNull(cutter.open())
        assertArrayEquals(audio, phrases.reduce { a, b -> a + b }, 0f)
        assertTrue(seconds(phrases).all { it < 5 })
    }

    @Test fun theCutsDoNotDependOnTheChunkSize() {
        val audio = tone(2.3) + silence(0.8) + tone(7.0) + silence(2.0) + tone(0.7) + silence(0.3)
        val whole = PhraseCutter().add(audio).map { it.size }
        for (chunk in listOf(160, 1600, 777)) assertEquals(whole, PhraseCutter().feed(audio, chunk).map { it.size })
    }
}
