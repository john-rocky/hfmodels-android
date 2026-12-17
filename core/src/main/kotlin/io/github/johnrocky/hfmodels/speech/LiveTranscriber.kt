package io.github.johnrocky.hfmodels.speech

import io.github.johnrocky.hfmodels.PreparedModel
import kotlinx.coroutines.flow.Flow

/** Mono 16 kHz PCM in [-1, 1]. One recording or collection at a time per model. */
interface LiveTranscriber : PreparedModel {
    suspend fun transcribe(pcm: FloatArray): String

    /** Each emission replaces the previous display. Complete the input to flush, cancel to discard. */
    fun transcribe(audio: Flow<FloatArray>): Flow<LiveTranscript>
}

/** Display [settled] followed directly by [interim]. The last update has no interim text. */
data class LiveTranscript(val settled: String, val interim: String, val isLast: Boolean)
