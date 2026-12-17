package io.github.johnrocky.modelshelf

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn

internal fun interface AudioSource {
    fun chunks(): Flow<FloatArray>
}

private const val RATE = 16_000
private const val BLOCK = RATE / 20 // 50 ms

internal object Microphone : AudioSource {
    @SuppressLint("MissingPermission") // MainActivity starts this source only after permission.
    override fun chunks() = flow {
        val channel = AudioFormat.CHANNEL_IN_MONO
        val format = AudioFormat.ENCODING_PCM_16BIT
        val minimum = AudioRecord.getMinBufferSize(RATE, channel, format)
        check(minimum > 0)
        val recorder = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, RATE, channel, format,
            maxOf(minimum, RATE * 2))
        try {
            currentCoroutineContext().ensureActive()
            recorder.startRecording()
            check(recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING)
            val buffer = ShortArray(BLOCK)
            var emptyReads = 0
            var used = 0
            while (true) {
                currentCoroutineContext().ensureActive()
                val n = recorder.read(buffer, used, BLOCK - used, AudioRecord.READ_NON_BLOCKING)
                check(n >= 0)
                if (n == 0) {
                    check(++emptyReads < 200)
                    delay(10)
                } else {
                    emptyReads = 0
                    used += n
                    if (used == BLOCK) {
                        emit(FloatArray(used) { buffer[it] / 32768f })
                        used = 0
                    }
                }
            }
        } finally {
            try {
                if (recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING) recorder.stop()
            } finally {
                recorder.release()
            }
        }
    }.flowOn(Dispatchers.IO).buffer(0)
}

internal class SpeechClip(private val samples: FloatArray) : AudioSource {
    val silent = samples.all { it == 0f }

    override fun chunks() = flow {
        val start = System.nanoTime()
        for (offset in samples.indices step BLOCK) {
            val end = minOf(offset + BLOCK, samples.size)
            val due = end * 1000L / RATE
            delay(due - (System.nanoTime() - start) / 1_000_000)
            emit(samples.copyOfRange(offset, end))
        }
    }

    companion object {
        fun read(bytes: ByteArray): SpeechClip {
            val wav = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            fun tag() = ByteArray(4).also { wav.get(it) }.decodeToString()
            require(tag() == "RIFF")
            wav.int
            require(tag() == "WAVE")
            var pcm = false
            while (wav.remaining() >= 8) {
                val id = tag()
                val size = wav.int
                require(size in 0..wav.remaining())
                val start = wav.position()
                when (id) {
                    "fmt " -> {
                        require(size >= 16 && wav.short.toInt() == 1 && wav.short.toInt() == 1 && wav.int == RATE)
                        pcm = wav.getShort(start + 14).toInt() == 16
                    }
                    "data" -> {
                        require(pcm && size % 2 == 0)
                        return SpeechClip(FloatArray(size / 2) { wav.short / 32768f })
                    }
                }
                wav.position(start + size + size % 2)
            }
            error("Missing WAV data")
        }
    }
}
