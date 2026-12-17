package io.github.johnrocky.hfmodels.mediapipe

import io.github.johnrocky.hfmodels.*
import io.github.johnrocky.hfmodels.catalog.Catalog
import java.io.File
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import org.junit.Assert.*
import org.junit.Test

class StreamingSpeakTest {
    @Test fun kokoroPinsOneCpuBundleForThisHandler() {
        val asset = generateSequence(File("").absoluteFile) { it.parentFile }
            .map { File(it, "core/src/main/assets/hfmodels/catalog.json") }.first { it.isFile }
        val entry = Catalog.parse(asset.readText()).defaultBinding("litert-community/Kokoro-82M")!!
        assertEquals("bdb0c6b9f81ad6622711236de0d1f1188b296fca", entry.modelCommit)
        assertEquals("apache-2.0", entry.descriptor.license.id)
        assertEquals(listOf(StreamingSpeak.id), entry.descriptor.tasks)
        val variant = entry.descriptor.variants.single()
        assertEquals("int8_fp16", variant.id)
        val handler = StreamingSpeak.handler
        assertEquals(handler.id, variant.handler.id)
        assertEquals(handler.abi, variant.handler.abi)
        assertEquals(handler.runtime, variant.runtime)
        assertTrue(variant.runtimeRange.contains(handler.runtimeVersion))
        assertFalse(variant.runtimeRange.contains("1.5.0"))
        val profile = variant.profiles.single()
        assertEquals("cpu", profile.id)
        assertEquals(BackendKind.CPU, profile.components["inference"])
        assertEquals(setOf(InputKind.TEXT), profile.enabledInputs)
        val file = variant.files.single()
        assertEquals(listOf("main"), profile.files)
        assertEquals("kokoro_int8_fp16.litertlm", file.path)
        assertEquals(294783298L, file.bytes)
        assertEquals("e7b931ee5d4b7104012a838c9eee240d19ea69cb3ca269041a3274f83dbb7fa1", file.sha256)
    }

    private val info = PreparedModelInfo(
        "test/model", "", "", DescriptorOrigin("", "", ""), BindingSource.EXPLICIT_REVISION,
        "", "cpu", "", "", 1, "", "", setOf(InputKind.TEXT), setOf(InputKind.TEXT),
        BackendPolicy.Auto, emptyMap(), emptyList(), emptyList(), VerificationLevel.UNVERIFIED, emptyList(), emptyMap(),
    )

    @Test fun chunksArriveBeforeCompletionAndCloseWaitsForCancellation() = runBlocking {
        val events = mutableListOf<String>()
        val first = SpeechChunk(floatArrayOf(.1f), 24000, listOf(WordTimestamp("Hello", 0f, .2f)))
        val model = SpeakerModel(info, listOf("af_heart"), { events += "released" }, { events += "closed" }) {
            _, _, send ->
            try {
                send(first)
                awaitCancellation()
            } finally {
                events += "cancelled"
            }
        }
        val received = CompletableDeferred<SpeechChunk>()
        val job = launch { model.synthesize("Hello there").collect { received.complete(it) } }
        assertEquals(first, withTimeout(5000) { received.await() })
        expect(ErrorCode.MODEL_BUSY) { model.synthesize("Again").collect() }
        model.closeAndJoin()
        job.join()
        model.closeAndJoin()
        assertEquals(listOf("cancelled", "closed", "released"), events)
        expect(ErrorCode.MODEL_CLOSED) { model.synthesize("Again").collect() }
    }

    @Test fun invalidInputAndNativeFailureLeaveTheSpeakerAvailable() = runBlocking {
        val chunk = SpeechChunk(floatArrayOf(.5f), 24000, emptyList())
        val model = SpeakerModel(info, listOf("am_adam"), {}, {}) { text, voice, send ->
            if (text == "bad") error("failed")
            check(voice == "am_adam")
            send(chunk)
        }
        try {
            expect(ErrorCode.INVALID_INPUT) { model.synthesize("hello").collect() }
            expect(ErrorCode.INVALID_INPUT) { model.synthesize(" ", "am_adam").collect() }
            expect(ErrorCode.INFERENCE_FAILED) { model.synthesize("bad", "am_adam").collect() }
            assertEquals(chunk, model.synthesize("hello", "am_adam").single())
        } finally {
            model.closeAndJoin()
        }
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
