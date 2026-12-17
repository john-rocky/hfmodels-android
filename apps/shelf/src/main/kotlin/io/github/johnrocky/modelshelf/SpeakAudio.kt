package io.github.johnrocky.modelshelf

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import io.github.johnrocky.hfmodels.mediapipe.SpeechChunk
import io.github.johnrocky.hfmodels.mediapipe.WordTimestamp
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.ReceiveChannel

internal fun interface SpeechOutput {
    suspend fun play(chunks: ReceiveChannel<SpeechChunk>, highlight: (Int) -> Unit)
}

/** The timestamps use the utterance clock, including words in later chunks. */
internal class PlaybackWords {
    private val times = mutableListOf<WordTimestamp>()
    private var next = 0

    fun add(words: List<WordTimestamp>) { times += words }

    fun at(seconds: Float): Int {
        while (next < times.size && seconds >= times[next].endSec) next++
        return if (next < times.size && seconds >= times[next].startSec) next else -1
    }
}

internal object PhoneSpeaker : SpeechOutput {
    override suspend fun play(chunks: ReceiveChannel<SpeechChunk>, highlight: (Int) -> Unit) {
        val first = chunks.receive()
        val rate = first.sampleRateHz
        val minimum = AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_FLOAT)
        check(minimum > 0)
        val track = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            .setAudioFormat(AudioFormat.Builder().setSampleRate(rate).setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                .setEncoding(AudioFormat.ENCODING_PCM_FLOAT).build())
            .setBufferSizeInBytes(maxOf(minimum, rate)) // at least 250 ms of mono floats
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
        try {
            track.setStartThresholdInFrames(minOf(first.samples.size, rate / 40, track.bufferCapacityInFrames))
            track.play()
            coroutineScope {
                val words = PlaybackWords()
                var written = 0L
                fun head() = track.playbackHeadPosition.toLong() and 0xffffffffL
                // The playback head stops during an underrun. The synthesis clock can run far ahead.
                val cursor = launch {
                    var previous: Int? = null
                    while (true) {
                        val index = words.at(head().toFloat() / rate)
                        if (index != previous) highlight(index)
                        previous = index
                        delay(25)
                    }
                }
                suspend fun write(chunk: SpeechChunk) {
                    check(chunk.sampleRateHz == rate)
                    words.add(chunk.wordTimestamps)
                    val pcm = chunk.samples
                    withContext(Dispatchers.IO) {
                        var offset = 0
                        while (offset < pcm.size) {
                            ensureActive()
                            val n = track.write(pcm, offset, minOf(rate / 20, pcm.size - offset), AudioTrack.WRITE_BLOCKING)
                            check(n > 0)
                            offset += n
                        }
                    }
                    written += pcm.size
                }
                write(first)
                for (chunk in chunks) write(chunk)
                val deadline = System.nanoTime() + (written - head()) * 1_000_000_000L / rate + 2_000_000_000L
                while (head() < written && System.nanoTime() < deadline) delay(20)
                cursor.cancel()
            }
        } finally {
            try {
                track.pause()
                track.flush()
            } finally {
                track.release()
            }
        }
    }
}
