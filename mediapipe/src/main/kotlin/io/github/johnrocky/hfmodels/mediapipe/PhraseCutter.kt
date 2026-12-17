package io.github.johnrocky.hfmodels.mediapipe

import kotlin.math.max
import kotlin.math.sqrt

/**
 * Cuts 16 kHz speech at a pause or at the quietest place before the model's window ends.
 * AudioTranscriber 1.4.0 reads longer audio in overlapping windows and can repeat or change words at each seam,
 * so every phrase is sent as a clip of its own.
 */
internal class PhraseCutter(windowMs: Int) {
    private val longest = (windowMs - 200) / FRAME_MS // Keep 200 ms clear of the window limit.
    private var samples = FloatArray(RATE * 10)
    private var size = 0
    private val levels = ArrayList<Float>()
    private var peak = 0.02f

    /** Adds audio and returns the phrases it completed. */
    fun add(audio: FloatArray): List<FloatArray> {
        if (size + audio.size > samples.size) samples = samples.copyOf(max(samples.size * 2, size + audio.size))
        audio.copyInto(samples, size)
        size += audio.size
        val phrases = ArrayList<FloatArray>()
        var offset = 0
        while (offset + (levels.size + 1) * FRAME <= size) {
            val start = offset + levels.size * FRAME
            var power = 0f
            for (i in start until start + FRAME) power += samples[i] * samples[i]
            val level = sqrt(power / FRAME)
            peak = max(peak * 0.995f, level)
            levels += level
            val cut = cutPoint() ?: continue
            if (cut.speech) phrases += samples.copyOfRange(offset, offset + cut.frame * FRAME)
            offset += cut.frame * FRAME
            levels.subList(0, cut.frame).clear()
        }
        if (offset > 0) {
            samples.copyInto(samples, 0, offset, size)
            size -= offset
        }
        return phrases
    }

    /** The phrase still being spoken, or null while there is only silence. */
    fun open(): FloatArray? = if (levels.any { !quiet(it) }) samples.copyOf(size) else null

    private class Cut(val frame: Int, val speech: Boolean)

    private fun cutPoint(): Cut? {
        val n = levels.size
        if (levels.all(::quiet)) return if (n > LEAD * 2) Cut(n - LEAD, false) else null
        if (n >= SHORTEST && (n - PAUSE until n).all { quiet(levels[it]) }) return Cut(n - PAUSE / 2, true)
        if (n < longest) return null
        // No pause in time. The level is summed over 100 ms so that one quiet frame inside a word does not win.
        val frame = (longest / 2 until n - 2).minBy { k -> (k - 2..k + 2).sumOf { levels[it].toDouble() } }
        return Cut(frame, true)
    }

    private fun quiet(level: Float) = level < max(0.004f, 0.08f * peak)

    companion object {
        const val RATE = 16_000
        private const val FRAME_MS = 20
        private const val FRAME = RATE * FRAME_MS / 1000
        private const val PAUSE = 30 // 600 ms
        private const val SHORTEST = 100 // 2 s
        private const val LEAD = 10 // 200 ms kept before speech
    }
}
