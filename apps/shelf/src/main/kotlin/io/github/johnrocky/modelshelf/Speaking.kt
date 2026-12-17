package io.github.johnrocky.modelshelf

import io.github.johnrocky.hfmodels.ErrorCode
import io.github.johnrocky.hfmodels.ModelException
import io.github.johnrocky.hfmodels.mediapipe.SpeechChunk
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

internal const val speakExample = "The library closes early on Friday, so please return the books before noon. " +
    "If you cannot come, call the front desk."
internal val speakVoices = listOf("af_heart", "am_adam")

enum class SpeakPhase { Ready, Loading, Preparing, Playing }

data class SpeakState(
    val phase: SpeakPhase = SpeakPhase.Ready,
    val text: String = speakExample,
    val voice: String = speakVoices.first(),
    val progress: Float? = null,
    val highlight: IntRange? = null,
    val problem: Problem? = null,
) {
    val busy get() = phase != SpeakPhase.Ready
}

internal class Speaking(private val holder: ModelHolder, private val scope: CoroutineScope) {
    private val mutable = MutableStateFlow(SpeakState())
    val state = mutable.asStateFlow()
    private var run: Job? = null
    internal var output: SpeechOutput = PhoneSpeaker

    fun edit(text: String) {
        if (!state.value.busy) mutable.update { it.copy(text = text, problem = null) }
    }

    fun chooseVoice(voice: String) {
        if (!state.value.busy) mutable.update { it.copy(voice = voice, problem = null) }
    }

    fun start() {
        val request = state.value
        if (request.busy || request.text.isBlank()) return
        val ready = SpeakState(text = request.text, voice = request.voice)
        mutable.value = ready.copy(phase = SpeakPhase.Loading)
        run = scope.launch {
            try {
                holder.withSpeaker { model ->
                    ensureActive()
                    val words = Regex("\\S+").findAll(request.text).map { it.range }.toList()
                    mutable.update { it.copy(phase = SpeakPhase.Preparing) }
                    coroutineScope {
                        // Let synthesis get ahead of the audio writes. Stop cancels both children.
                        val chunks = model.synthesize(request.text, request.voice).forPlayback { count ->
                            mutable.update { it.copy(progress = (count.toFloat() / words.size).coerceAtMost(1f)) }
                        }.buffer(1).produceIn(this)
                        output.play(chunks) { index ->
                            mutable.update { it.copy(phase = SpeakPhase.Playing, highlight = words.getOrNull(index)) }
                        }
                    }
                }
                ensureActive()
                mutable.value = ready
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                ensureActive()
                val problem = when ((error as? ModelException)?.code) {
                    ErrorCode.INVALID_INPUT -> Problem("Try different text or another voice.")
                    ErrorCode.INFERENCE_FAILED -> Problem("Couldn’t read this text. Try a shorter passage.")
                    else -> problemOf(error)
                }
                mutable.value = ready.copy(problem = problem)
            }
        }
    }

    fun stop() {
        if (!state.value.busy) return
        run?.cancel()
        mutable.value = SpeakState(text = state.value.text, voice = state.value.voice)
    }
}

/** Decide once, on the first nonempty chunk. Time starts after the model has loaded. */
internal fun Flow<SpeechChunk>.forPlayback(
    now: () -> Long = System::nanoTime,
    progress: (Int) -> Unit,
): Flow<SpeechChunk> = flow {
    val waiting = mutableListOf<SpeechChunk>()
    var stream: Boolean? = null
    var words = 0
    val start = now()
    collect { chunk ->
        currentCoroutineContext().ensureActive()
        if (chunk.samples.isEmpty()) return@collect
        check(chunk.sampleRateHz > 0)
        if (stream == null) {
            val duration = chunk.samples.size * 1_000_000_000L / chunk.sampleRateHz
            stream = now() - start < duration
        }
        if (stream == true) emit(chunk) else {
            waiting += chunk
            words += chunk.wordTimestamps.size
            progress(words)
        }
    }
    if (stream == null) throw ModelException(ErrorCode.INFERENCE_FAILED, "No speech generated")
    for (chunk in waiting) emit(chunk)
}
