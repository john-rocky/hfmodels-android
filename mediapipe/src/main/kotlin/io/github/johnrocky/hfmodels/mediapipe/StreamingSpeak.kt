package io.github.johnrocky.hfmodels.mediapipe

import com.google.mediapipe.tasks.audio.texttospeech.SynthesisOptions
import com.google.mediapipe.tasks.audio.texttospeech.TextToSpeech
import com.google.mediapipe.tasks.audio.texttospeech.TextToSpeechOptions
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.core.Delegate
import io.github.johnrocky.hfmodels.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.flowOn

/** MediaPipe text to speech. Collect the stream once per utterance. */
object StreamingSpeak : Task<StreamingSpeaker> {
    override val id = "speak"
    override val handler: Handler<StreamingSpeaker> = SpeakHandler
}

interface StreamingSpeaker : PreparedModel {
    val voices: List<String>
    fun synthesize(text: String, voice: String = "af_heart"): Flow<SpeechChunk>
}

/** Mono float PCM. An empty list means no word times were supplied for this chunk. */
data class SpeechChunk(val samples: FloatArray, val sampleRateHz: Int, val wordTimestamps: List<WordTimestamp>)

/** Seconds from the beginning of the utterance. */
data class WordTimestamp(val word: String, val startSec: Float, val endSec: Float)

private object SpeakHandler : Handler<StreamingSpeaker> {
    override val id = "mediapipe.speak"
    override val abi = 1
    override val runtime = "mediapipe"
    override val runtimeVersion: String = BuildConfig.MEDIAPIPE_VERSION

    override fun prepare(
        local: LocalModel<StreamingSpeaker>, host: PrepareHost, onProgress: (LoadEvent) -> Unit,
    ): StreamingSpeaker {
        val profile = local.plan.profile
        if (profile.components["inference"] != BackendKind.CPU)
            throw ModelException(ErrorCode.UNSUPPORTED_CONFIGURATION, "Select CPU for speech synthesis")
        val file = local.files["main"] ?: throw ModelException(ErrorCode.MANIFEST_INVALID, "Missing main model in profile")
        if (!file.isFile) throw ModelException(ErrorCode.OFFLINE_CACHE_MISS, "Model file is missing")
        onProgress(LoadEvent.Initializing(profile.id))
        return native(ErrorCode.INITIALIZATION_FAILED) {
            val base = BaseOptions.builder().setModelAssetPath(file.absolutePath).setDelegate(Delegate.CPU).build()
            val task = TextToSpeech.create(TextToSpeechOptions(
                baseOptions = base, defaultVoiceId = "af_heart", speakingRate = 1.0f,
                cacheDirectory = host.cacheDir.absolutePath,
            ))
            try {
                val voices = task.listVoices().map { it.voiceId }
                SpeakerModel(modelInfo(local, host, BackendKind.CPU), voices, host::onModelClosed, { task.close() }) {
                    text, voice, send ->
                    task.synthesizeStream(text, SynthesisOptions(voice, null)).collect { chunk ->
                        send(SpeechChunk(chunk.samples, chunk.sampleRateHz, chunk.wordTimestamps.map {
                            WordTimestamp(it.word, it.startSec, it.endSec)
                        }))
                    }
                }
            } catch (failure: Throwable) {
                task.close()
                throw failure
            }
        }
    }
}

internal class SpeakerModel(
    override val info: PreparedModelInfo,
    override val voices: List<String>,
    private val released: (StreamingSpeaker) -> Unit,
    private val dispose: () -> Unit,
    private val stream: suspend (String, String, suspend (SpeechChunk) -> Unit) -> Unit,
) : StreamingSpeaker {
    private var active: Job? = null
    private var closing = false
    private val closed = CompletableDeferred<Unit>()

    override fun synthesize(text: String, voice: String): Flow<SpeechChunk> = channelFlow {
        synchronized(this@SpeakerModel) {
            if (closing) throw ModelException(ErrorCode.MODEL_CLOSED, "Speaker closed")
            if (active != null) throw ModelException(ErrorCode.MODEL_BUSY, "Synthesis in progress")
            if (text.isBlank() || voice !in voices) throw ModelException(ErrorCode.INVALID_INPUT, "Expected text and a known voice")
            active = coroutineContext.job
        }
        try {
            native(ErrorCode.INFERENCE_FAILED) {
                stream(text, voice) { chunk -> send(chunk) }
            }
        } finally {
            synchronized(this@SpeakerModel) { active = null }
        }
    }.buffer(0).flowOn(Dispatchers.Default)

    override fun close() {
        val running = synchronized(this) {
            if (closing) return
            closing = true
            active
        }
        running?.cancel()
        // The producer owns native work. Wait for it to unwind even when the caller closes from collect.
        CoroutineScope(Dispatchers.IO).launch {
            try {
                running?.join()
                try { native(ErrorCode.INFERENCE_FAILED) { dispose() } } finally { released(this@SpeakerModel) }
                closed.complete(Unit)
            } catch (failure: Throwable) {
                closed.completeExceptionally(failure)
            }
        }
    }

    override suspend fun closeAndJoin() {
        close()
        withContext(NonCancellable) { closed.await() }
    }
}

private inline fun <T> native(code: ErrorCode, block: () -> T): T = try {
    block()
} catch (e: CancellationException) {
    throw e
} catch (e: ModelException) {
    throw e
} catch (e: Throwable) {
    throw ModelException(if (e is LinkageError) ErrorCode.NATIVE_MODULE_MISSING else code,
        "TextToSpeech failed: ${e.javaClass.simpleName}", cause = e)
}
