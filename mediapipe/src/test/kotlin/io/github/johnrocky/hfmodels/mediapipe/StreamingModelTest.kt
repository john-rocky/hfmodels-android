package io.github.johnrocky.hfmodels.mediapipe

import io.github.johnrocky.hfmodels.*
import io.github.johnrocky.hfmodels.speech.LiveTranscript
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import org.junit.Assert.*
import org.junit.Test

class StreamingModelTest {
    private val info = PreparedModelInfo(
        "test/model", "", "", DescriptorOrigin("", "", ""), BindingSource.EXPLICIT_REVISION,
        "", "cpu", "", "", 1, "", "", setOf(InputKind.AUDIO), setOf(InputKind.AUDIO),
        BackendPolicy.Auto, emptyMap(), emptyList(), emptyList(), VerificationLevel.UNVERIFIED, emptyList(), emptyMap(),
    )
    private val input = floatArrayOf(0.5f)
    private val calls = mutableListOf<String>()
    private val ready = Piece("One", true, 0, 200)
    private var beforeRead: (Int) -> Unit = {}
    private var opens = 0
    private fun model() = StreamingModel(info, { calls += "released" }) {
        val thread = Thread.currentThread()
        calls += "open${++opens}"
        object : Engine {
            var count = 0
            override fun transcribe(samples: FloatArray, end: Boolean): List<Piece> {
                check(Thread.currentThread() === thread)
                calls += if (end) "clip" else "push"
                beforeRead(++count)
                return when {
                    end -> listOf(Piece("New", true, 0, 200))
                    count == 1 -> listOf(ready, Piece("too long", false, 200, 400))
                    else -> listOf(ready, Piece("two", false, 200, 400))
                }
            }
            override fun finish(): List<Piece> {
                calls += "finish"
                count = 0
                return listOf(Piece("two.", true, 200, 450))
            }
            override fun close() {
                check(Thread.currentThread() === thread)
                calls += "close"
            }
        }
    }

    @Test fun interimIsReplacedAndTailAppendedOnTwoStreams() = runBlocking {
        val model = model()
        repeat(2) {
            val updates = model.transcribe(flowOf(input, input)).toList()
            assertEquals(listOf(
                LiveTranscript("One", " too long", false),
                LiveTranscript("One", " two", false),
                LiveTranscript("One two.", "", true),
            ), updates)
        }
        assertEquals("New", model.transcribe(input))
        model.closeAndJoin()
        model.closeAndJoin()
        assertEquals(listOf("open1", "push", "push", "finish", "push", "push", "finish", "clip", "close", "released"), calls)
    }

    @Test fun emptyAudioNeverEntersNativeCode() = runBlocking {
        val model = model()
        assertEquals("", model.transcribe(floatArrayOf()))
        assertEquals(LiveTranscript("", "", true), model.transcribe(flowOf(floatArrayOf())).single())
        model.closeAndJoin()
        assertEquals(listOf("open1", "close", "released"), calls)
    }

    @Test fun cancellationDiscardsTheOldEngine() = runBlocking {
        val model = model()
        val partial = CompletableDeferred<Unit>()
        val job = launch {
            model.transcribe(flow { emit(input); awaitCancellation() }).collect { partial.complete(Unit) }
        }
        partial.await()
        expect(ErrorCode.MODEL_BUSY) { model.transcribe(input) }
        job.cancelAndJoin()
        assertEquals("New", model.transcribe(input))
        model.closeAndJoin()
        assertEquals(listOf("open1", "push", "close", "open2", "clip", "close", "released"), calls)
    }

    @Test fun failureInMiddleAllowsFreshStart() = runBlocking {
        val model = model()
        beforeRead = { if (it == 2) error("native") }
        expect(ErrorCode.INFERENCE_FAILED) { model.transcribe(flowOf(input, input)).collect() }
        assertEquals("New", model.transcribe(input))
        assertEquals(2, opens)
        expect(ErrorCode.INVALID_INPUT) { model.transcribe(floatArrayOf(Float.NaN)) }
        model.closeAndJoin()
        expect(ErrorCode.MODEL_CLOSED) { model.transcribe(input) }
    }

    @Test fun sourceFailureIsTypedAndReleasesTheEngine() = runBlocking {
        val model = model()
        expect(ErrorCode.INVALID_INPUT) {
            model.transcribe(flow { emit(input); error("source failed") }).collect()
        }
        model.closeAndJoin()
        assertEquals(listOf("open1", "push", "close", "released"), calls)
    }

    @Test fun closeWaitsForNativeCallAndCancelsFurtherWork() = runBlocking {
        val model = model()
        val started = CompletableDeferred<Unit>()
        val gate = CountDownLatch(1)
        beforeRead = {
            started.complete(Unit)
            check(gate.await(5, TimeUnit.SECONDS))
            calls += "returned"
        }
        val running = launch { model.transcribe(flowOf(input, input)).collect() }
        started.await()
        model.close()
        val close = async(start = CoroutineStart.UNDISPATCHED) { model.closeAndJoin() }
        assertFalse(close.isCompleted)
        gate.countDown()
        close.await()
        running.join()
        assertTrue(running.isCancelled)
        assertEquals(listOf("open1", "push", "returned", "close", "released"), calls)
    }

    private suspend fun expect(code: ErrorCode, block: suspend () -> Unit) {
        try {
            block()
            fail("Expected $code")
        } catch (e: ModelException) {
            assertEquals(code, e.code)
        }
    }
}
