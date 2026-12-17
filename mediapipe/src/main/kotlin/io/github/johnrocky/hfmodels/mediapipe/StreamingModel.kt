package io.github.johnrocky.hfmodels.mediapipe

import io.github.johnrocky.hfmodels.ErrorCode
import io.github.johnrocky.hfmodels.ModelException
import io.github.johnrocky.hfmodels.PreparedModelInfo
import io.github.johnrocky.hfmodels.speech.LiveTranscript
import io.github.johnrocky.hfmodels.speech.LiveTranscriber
import java.util.concurrent.Executors
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.catch

internal interface Engine : AutoCloseable {
    fun transcribe(samples: FloatArray, end: Boolean): List<Piece>
    fun finish(): List<Piece>
}

internal data class Piece(val text: String, val settled: Boolean, val fromMs: Long, val toMs: Long)

private class Recording {
    private val confirmed = StringBuilder()
    private val seen = mutableSetOf<Piece>()
    private var pending = ""

    fun update(pieces: List<Piece>, last: Boolean): LiveTranscript {
        // A flush may contain only the tail. Preserve earlier final segments and ignore exact
        // timestamped repeats. A new hypothesis replaces the previous one, even if shorter.
        if (pieces.isNotEmpty()) {
            val draft = StringBuilder()
            for (piece in pieces) {
                if (!piece.settled) draft.appendSegment(piece.text)
                else if (seen.add(piece)) confirmed.appendSegment(piece.text)
            }
            pending = draft.toString()
        }
        if (last) {
            confirmed.appendSegment(pending)
            pending = ""
        }
        val interim = if (needsSpace(confirmed, pending)) " $pending" else pending
        return LiveTranscript(confirmed.toString(), interim, last)
    }

    // Same boundary rule as AudioTranscriberResult.getText().
    private fun needsSpace(left: CharSequence, right: String) =
        left.lastOrNull()?.isWhitespace() == false && right.firstOrNull()?.isWhitespace() == false

    private fun StringBuilder.appendSegment(text: String) {
        if (needsSpace(this, text)) append(' ')
        append(text)
    }
}

internal class StreamingModel(
    override val info: PreparedModelInfo,
    private val released: (LiveTranscriber) -> Unit,
    private val create: () -> Engine,
) : LiveTranscriber {
    private val worker = Executors.newSingleThreadExecutor { Thread(it, "hfmodels-transcribe") }.asCoroutineDispatcher()
    private val closed = CompletableDeferred<Unit>()
    private var closing = false
    private var active: Job? = null

    // Access to the engine, including creation and teardown, stays on one thread.
    private var engine: Engine? = null
    internal var trace: ((String, List<Piece>) -> Unit)? = null

    init {
        try {
            runBlocking(worker) { open() }
        } catch (failure: Throwable) {
            worker.close()
            throw failure
        }
    }

    private fun open() = engine ?: native(ErrorCode.INITIALIZATION_FAILED) { create() }.also { engine = it }

    private fun discard() {
        val old = engine
        engine = null
        native(ErrorCode.INFERENCE_FAILED) { old?.close() }
    }

    private inline fun <T> native(code: ErrorCode, block: () -> T): T = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: ModelException) {
        throw e
    } catch (e: Throwable) {
        throw ModelException(if (e is LinkageError) ErrorCode.NATIVE_MODULE_MISSING else code,
            "AudioTranscriber failed: ${e.javaClass.simpleName}", cause = e)
    }

    override suspend fun transcribe(pcm: FloatArray): String = exclusive {
        if (pcm.isEmpty()) "" else Recording().update(call(pcm, true), true).settled
    }

    override fun transcribe(audio: Flow<FloatArray>) = flow {
        exclusive {
            val recording = Recording()
            var started = false
            audio.catch { error ->
                if (error is CancellationException || error is ModelException) throw error
                throw ModelException(ErrorCode.INVALID_INPUT, "Audio source failed", cause = error)
            }.collect { samples ->
                if (samples.isNotEmpty()) {
                    started = true
                    val pieces = call(samples, false)
                    if (pieces.isNotEmpty()) emit(recording.update(pieces, false))
                }
            }
            val tail = if (started) call(null, true) else emptyList()
            emit(recording.update(tail, true))
        }
    }

    private suspend fun call(samples: FloatArray?, end: Boolean) = withContext(worker) {
        if (samples != null && samples.any { it !in -1f..1f }) {
            throw ModelException(ErrorCode.INVALID_INPUT, "Expected mono PCM in [-1, 1]")
        }
        val current = open()
        ensureActive()
        val result = native(ErrorCode.INFERENCE_FAILED) {
            if (samples == null) current.finish() else current.transcribe(samples, end)
        }
        trace?.invoke(if (samples == null) "finish" else if (end) "whole" else "chunk", result)
        result
    }

    private suspend fun <T> exclusive(block: suspend () -> T): T = coroutineScope {
        synchronized(this@StreamingModel) {
            if (closing) throw ModelException(ErrorCode.MODEL_CLOSED, "Transcriber closed")
            if (active != null) throw ModelException(ErrorCode.MODEL_BUSY, "Transcription in progress")
            active = coroutineContext.job
        }
        try {
            block()
        } catch (failure: Throwable) {
            // No reset contract for a partially consumed stream. Destroy it before allowing reuse.
            try {
                val cleanup = synchronized(this@StreamingModel) {
                    if (closing) null else CoroutineScope(worker).async { discard() }
                }
                withContext(NonCancellable) { cleanup?.await() }
            } catch (cleanup: Throwable) {
                failure.addSuppressed(cleanup)
            }
            throw failure
        } finally {
            synchronized(this@StreamingModel) {
                active = null
            }
        }
    }

    override fun close() {
        val running = synchronized(this) {
            if (closing) return
            closing = true
            active
        }
        running?.cancel()
        // Queue behind any in-flight JNI call. Do not wait on the collector itself, which
        // may be the caller of closeAndJoin().
        release()
    }

    private fun release() {
        CoroutineScope(worker).launch {
            try {
                try { discard() } finally { released(this@StreamingModel) }
                closed.complete(Unit)
            } catch (failure: Throwable) {
                closed.completeExceptionally(failure)
            } finally {
                worker.close()
            }
        }
    }

    override suspend fun closeAndJoin() {
        close()
        withContext(NonCancellable) { closed.await() }
    }
}
