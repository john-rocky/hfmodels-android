package io.github.johnrocky.hfmodels.mediapipe

import android.net.TrafficStats
import android.os.Process
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.johnrocky.hfmodels.*
import io.github.johnrocky.hfmodels.speech.LiveTranscript
import io.github.johnrocky.hfmodels.speech.LiveTranscriber
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.flow
import org.json.JSONObject
import org.junit.Test
import org.junit.runner.RunWith

/** -e fixtures DIR (two distinct speech WAVs with .txt references, include a multi-window clip)
 *  -e backend cpu|gpu -e network offline|any|unmetered. First by-id load needs the network. */
@RunWith(AndroidJUnit4::class)
class ParakeetDeviceTest {
    private val args = InstrumentationRegistry.getArguments()
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val ref = ModelRef("litert-community/parakeet-tdt-0.6b-v3")
    private fun log(line: String) = Log.i("hfmodels-transcribe", "RESULT $line")

    @Test fun clipsAndCancellation(): Unit = runBlocking {
        val fixtures = File(requireNotNull(args.getString("fixtures")))
        val files = fixtures.listFiles().orEmpty().filter { it.extension.equals("wav", true) }.sortedBy { it.name }
        require(files.size >= 2) { "Supply two distinct speech clips for cancellation" }
        val backend = BackendKind.valueOf((args.getString("backend") ?: "cpu").uppercase())
        require(backend != BackendKind.NPU)
        val network = NetworkPolicy.entries.single { it.name.equals(args.getString("network") ?: "offline", true) }
        val options = LoadOptions(backendPolicy = BackendPolicy.Require(backend), networkPolicy = network)
        val models = HfModels(context)
        try {
            // An absent artifact, without deleting a real download or altering the model store.
            val entry = checkNotNull(BundledCatalog.load(context).defaultBinding(ref.repoId))
            val missing = JSONObject(entry.descriptorJson)
            missing.getJSONArray("variants").getJSONObject(0).getJSONArray("files").getJSONObject(0)
                .put("path", "absent.litertlm").put("sha256", "0".repeat(64))
            try {
                models.fromPretrained(ref.copy(revision = entry.modelCommit), LiveTranscribe,
                    options.copy(networkPolicy = NetworkPolicy.Offline, descriptorJson = missing.toString()))
                error("Missing model loaded")
            } catch (e: ModelException) {
                log("step=missing code=${e.code}")
                check(e.code == ErrorCode.OFFLINE_CACHE_MISS)
            }

            // Sample UID counters after file delivery to separate the SDK download from inference.
            // Counters include unrelated traffic in this UID and cannot identify contents or destination.
            var before = TrafficStats.UNSUPPORTED.toLong()
            val model = models.fromPretrained(ref, LiveTranscribe, options) {
                if (it == LoadEvent.Verifying) before = TrafficStats.getUidTxBytes(Process.myUid())
            }
            log("step=load backend=$backend commit=${model.info.commit} binding=${model.info.bindingSource}")
            check(model.info.commit == entry.modelCommit && model.info.components.getValue("inference").initialized == backend)
            var sample = 0
            (model as StreamingModel).trace = { op, size, text ->
                log("step=raw op=$op at_ms=${sample / 16} phrase_ms=${size / 16} text=$text")
            }
            val reference = mutableMapOf<File, List<LiveTranscript>>()
            for (file in files) {
                val pcm = wav(file)
                val expected = File(fixtures, "${file.nameWithoutExtension}.txt").readText().trim()
                sample = pcm.size
                val start = System.nanoTime()
                val text = model.transcribe(pcm)
                val elapsed = ms(start)
                log("step=whole clip=${file.name} audio_ms=${pcm.size / 16} first_ms=${if (text.isBlank()) null else elapsed} " +
                    "total_ms=$elapsed exact=${text.trim() == expected} text=$text expected=$expected")
                val updates = stream(model, file, pcm) { sample = it }
                log("step=compare clip=${file.name} same_as_whole=${updates.last().settled == text} " +
                    "exact=${updates.last().settled.trim() == expected}")
                reference[file] = updates
            }

            val speech = files.filter { reference.getValue(it).last().settled.isNotBlank() }
            val a = speech.maxBy { it.length() }
            val b = speech.first { reference.getValue(it).last().settled != reference.getValue(a).last().settled }
            val pcm = wav(a)
            var partial = ""
            var pushed = 0
            val job = launch {
                model.transcribe(flow {
                    // Leave the source open even for a short clip. Never flush the cancelled run.
                    while (true) {
                        for (i in pcm.indices step 1600) {
                            val end = minOf(i + 1600, pcm.size)
                            pushed += end - i
                            sample = pushed
                            emit(pcm.copyOfRange(i, end))
                        }
                    }
                }).collect {
                    val text = it.settled + it.interim
                    if (text.isNotBlank() && pushed >= pcm.size / 2) {
                        partial = text
                        awaitCancellation()
                    }
                }
            }
            try {
                withTimeout(120_000) { while (partial.isBlank()) delay(10) }
            } finally {
                job.cancelAndJoin()
            }
            log("step=cancel at_ms=${pushed / 16} text=$partial")
            val after = stream(model, b, wav(b)) { sample = it }
            val same = after.last() == reference.getValue(b).last()
            log("step=restart same_text=$same text=${after.last().settled}")
            check(same) { "The run after a cancel differs from the first run, inspect the raw phrases" }
            model.closeAndJoin()
            model.closeAndJoin()
            log("step=close_twice ok=true")
            delay(5_000)
            val afterClose = TrafficStats.getUidTxBytes(Process.myUid())
            log("step=uid_traffic tx_before=$before tx_after=$afterClose")
        } catch (e: Throwable) {
            log("step=failed error=$e")
            throw e
        } finally {
            models.closeAndJoin()
        }
    }

    private fun ms(start: Long) = (System.nanoTime() - start) / 1e6

    private suspend fun stream(model: LiveTranscriber, file: File, pcm: FloatArray, position: (Int) -> Unit): List<LiveTranscript> {
        val start = System.nanoTime()
        var first: Double? = null
        val updates = mutableListOf<LiveTranscript>()
        model.transcribe(flow {
            for (i in pcm.indices step 1600) {
                val end = minOf(i + 1600, pcm.size)
                position(end)
                emit(pcm.copyOfRange(i, end))
            }
        }).collect {
            if (first == null && (it.settled + it.interim).isNotBlank()) first = ms(start)
            updates += it
        }
        check(updates.last().isLast && updates.count { it.isLast } == 1)
        log("step=stream clip=${file.name} audio_ms=${pcm.size / 16} first_ms=$first total_ms=${ms(start)} " +
            "updates=${updates.size} text=${updates.last().settled}")
        check(updates.last().interim.isEmpty())
        return updates
    }

    private fun wav(file: File): FloatArray {
        val data = ByteBuffer.wrap(file.readBytes()).order(ByteOrder.LITTLE_ENDIAN)
        fun tag() = ByteArray(4).also { data.get(it) }.decodeToString()
        require(tag() == "RIFF")
        data.int
        require(tag() == "WAVE")
        var mono = false
        while (data.remaining() >= 8) {
            val key = tag()
            val length = data.int
            require(length in 0..data.remaining())
            val next = data.position() + length + length % 2
            if (key == "fmt ") {
                require(data.short.toInt() == 1 && data.short.toInt() == 1 && data.int == 16000)
                data.position(data.position() + 6)
                mono = data.short.toInt() == 16
            } else if (key == "data") {
                require(mono && length > 0 && length % 2 == 0)
                return FloatArray(length / 2) { data.short / 32768f }
            }
            data.position(next)
        }
        error("No PCM data in $file")
    }
}
