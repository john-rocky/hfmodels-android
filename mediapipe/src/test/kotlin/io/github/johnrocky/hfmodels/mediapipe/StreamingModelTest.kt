package io.github.johnrocky.hfmodels.mediapipe

import io.github.johnrocky.hfmodels.*
import io.github.johnrocky.hfmodels.speech.LiveTranscript
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class StreamingModelTest {
    private val info = PreparedModelInfo(
        "test/model", "", "", DescriptorOrigin("", "", ""), BindingSource.EXPLICIT_REVISION,
        "", "cpu", "", "", 1, "", "", setOf(InputKind.AUDIO), setOf(InputKind.AUDIO),
        BackendPolicy.Auto, emptyMap(), emptyList(), emptyList(), VerificationLevel.UNVERIFIED, emptyList(), emptyMap(),
    )
    private val input = FloatArray(16_000) { if (it % 2 == 0) 0.5f else -0.5f }
    private val pause = FloatArray(16_000)
    private val calls = mutableListOf<String>()
    private var beforeRead: (Int) -> Unit = {}
    private var opens = 0
    private fun model(windowMs: Int = inputWindowMs(JSONObject())) = StreamingModel(info, windowMs, { calls += "released" }) {
        val thread = Thread.currentThread()
        calls += "open${++opens}"
        object : Engine {
            var count = 0
            override fun transcribe(phrase: FloatArray): String {
                check(Thread.currentThread() === thread)
                calls += "read"
                beforeRead(++count)
                return " ${phrase.size * 10 / 16_000} "
            }
            override fun close() {
                check(Thread.currentThread() === thread)
                calls += "close"
            }
        }
    }

    @Test fun sixSecondsStayTogetherOnlyWithTheLongerWindow() = runBlocking {
        val audio = FloatArray(6 * 16_000) { 0.5f }
        val longer = JSONObject().put("input_milliseconds", 8_000)
        for ((config, expected) in listOf(JSONObject() to "24 36", longer to "60")) {
            val model = model(inputWindowMs(config))
            try {
                assertEquals(expected, model.transcribe(audio))
                assertEquals(expected, model.transcribe(flowOf(audio)).last().settled)
            } finally {
                model.closeAndJoin()
            }
        }
    }

    @Test fun invalidWindowFailsWithManifestError() = runBlocking {
        expect(ErrorCode.MANIFEST_INVALID) { inputWindowMs(JSONObject().put("input_milliseconds", 0)) }
    }

    @Test fun draftsAreReplacedAndPhrasesStay() = runBlocking {
        val model = model()
        repeat(2) {
            val updates = model.transcribe(flowOf(input, input, pause, input)).toList()
            assertEquals(listOf(
                LiveTranscript("", "10", false),
                LiveTranscript("", "20", false),
                LiveTranscript("23", "", false),
                LiveTranscript("23", " 12", false),
                LiveTranscript("23 12", "", true),
            ), updates)
        }
        assertEquals("23 12", model.transcribe(input + input + pause + input))
        model.closeAndJoin()
        model.closeAndJoin()
        assertEquals(listOf("close", "released"), calls.takeLast(2))
    }

    @Test fun silenceNeverEntersNativeCode() = runBlocking {
        val model = model()
        assertEquals("", model.transcribe(floatArrayOf()))
        assertEquals("", model.transcribe(FloatArray(160_000)))
        assertEquals(LiveTranscript("", "", true), model.transcribe(flowOf(floatArrayOf(), pause, pause)).single())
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
        assertEquals("10", model.transcribe(input))
        model.closeAndJoin()
        assertEquals(listOf("open1", "read", "close", "open2", "read", "close", "released"), calls)
    }

    @Test fun failureInMiddleAllowsFreshStart() = runBlocking {
        val model = model()
        beforeRead = { if (it == 2) error("native") }
        expect(ErrorCode.INFERENCE_FAILED) { model.transcribe(flowOf(input, input)).collect() }
        assertEquals("10", model.transcribe(input))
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
        assertEquals(listOf("open1", "read", "close", "released"), calls)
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
        assertEquals(listOf("open1", "read", "returned", "close", "released"), calls)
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
