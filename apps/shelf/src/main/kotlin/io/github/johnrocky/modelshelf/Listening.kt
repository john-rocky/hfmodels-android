package io.github.johnrocky.modelshelf

import io.github.johnrocky.hfmodels.ErrorCode
import io.github.johnrocky.hfmodels.ModelException
import kotlin.math.sqrt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class ListenPhase { Ready, Loading, Listening, Finishing, Finished }

data class ListenState(
    val phase: ListenPhase = ListenPhase.Ready,
    val settled: String = "",
    val interim: String = "",
    val level: Float = 0f,
    val problem: Problem? = null,
    val example: Boolean = false,
) {
    val busy get() = phase != ListenPhase.Ready && phase != ListenPhase.Finished
}

internal class Listening(private val holder: ModelHolder, private val scope: CoroutineScope) {
    private val mutable = MutableStateFlow(ListenState())
    val state = mutable.asStateFlow()
    private var run: Job? = null
    private var capture: Job? = null

    fun start(source: AudioSource, example: Boolean = false) {
        if (state.value.busy) return
        mutable.value = ListenState(ListenPhase.Loading, example = example)
        run = scope.launch {
            try {
                holder.withTranscriber { model ->
                    ensureActive()
                    // Stop cancels only capture. Buffered audio still reaches the recognizer,
                    // and normal flow completion requests the final tail.
                    val chunks = channelFlow {
                        capture = launch {
                            mutable.update { it.copy(phase = ListenPhase.Listening) }
                            source.chunks().collect { samples ->
                                val power = samples.sumOf { (it * it).toDouble() } / samples.size.coerceAtLeast(1)
                                val level = sqrt(sqrt(power)).toFloat().coerceIn(0f, 1f)
                                mutable.update { it.copy(level = level) }
                                send(samples)
                            }
                        }
                    }.buffer(50)
                    model.transcribe(chunks).collect { update ->
                        ensureActive()
                        mutable.update { it.copy(settled = update.settled, interim = update.interim) }
                    }
                    ensureActive()
                    mutable.update { it.copy(phase = ListenPhase.Finished, level = 0f) }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                ensureActive()
                val problem = when ((error as? ModelException)?.code) {
                    ErrorCode.INVALID_INPUT -> Problem("Couldn’t read the audio. Check the input and try again.")
                    ErrorCode.INFERENCE_FAILED -> Problem("Transcription stopped. Tap Start to try again.")
                    else -> problemOf(error)
                }
                mutable.value = ListenState(problem = problem)
            }
        }
    }

    fun stop() {
        when (state.value.phase) {
            ListenPhase.Loading -> cancel()
            ListenPhase.Listening -> {
                mutable.update { it.copy(phase = ListenPhase.Finishing, level = 0f) }
                capture?.cancel()
            }
            else -> Unit
        }
    }

    fun cancel() {
        if (!state.value.busy) return
        run?.cancel()
        mutable.value = ListenState()
    }

    fun clear() {
        cancel()
        mutable.value = ListenState()
    }
}
