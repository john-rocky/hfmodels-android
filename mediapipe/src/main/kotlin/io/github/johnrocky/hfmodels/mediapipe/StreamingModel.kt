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
    /** The text of one complete phrase. Nothing is carried over to the next call. */
    fun transcribe(phrase: FloatArray): String
}

/** The text shown so far. */
private class Recording {
    private val confirmed = StringBuilder()

    fun settle(text: String) {
        val words = text.trim()
        if (words.isEmpty()) return
        if (confirmed.isNotEmpty()) confirmed.append(' ')
        confirmed.append(words)
    }

    fun show(draft: String, last: Boolean = false): LiveTranscript {
        val words = draft.trim()
        return LiveTranscript(confirmed.toString(), if (confirmed.isEmpty() || words.isEmpty()) words else " $words", last)
    }
}

internal class StreamingModel(
    override val info: PreparedModelInfo,
    private val windowMs: Int,
    private val released: (LiveTranscriber) -> Unit,
    private val create: () -> Engine,
) : LiveTranscriber {
    private val worker = Executors.newSingleThreadExecutor { Thread(it, "hfmodels-transcribe") }.asCoroutineDispatcher()
    private val closed = CompletableDeferred<Unit>()
    private var closing = false
    private var active: Job? = null

    // Access to the engine, including creation and teardown, stays on one thread.
    private var engine: Engine? = null
    internal var trace: ((String, Int, String) -> Unit)? = null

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
        val cutter = PhraseCutter(windowMs)
        val recording = Recording()
        for (phrase in cutter.addChecked(pcm)) recording.settle(read("phrase", phrase))
        cutter.open()?.let { recording.settle(read("tail", it)) }
        recording.show("", last = true).settled
    }

    override fun transcribe(audio: Flow<FloatArray>) = flow {
        exclusive {
            val cutter = PhraseCutter(windowMs)
            val recording = Recording()
            var unread = 0
            val maxWait = windowMs * (PhraseCutter.RATE / 1000L)
            var wait = DRAFT_EVERY
            audio.catch { error ->
                if (error is CancellationException || error is ModelException) throw error
                throw ModelException(ErrorCode.INVALID_INPUT, "Audio source failed", cause = error)
            }.collect { samples ->
                unread += samples.size
                for (phrase in cutter.addChecked(samples)) {
                    recording.settle(read("phrase", phrase))
                    emit(recording.show(""))
                    unread = 0
                }
                if (unread < wait) return@collect
                unread = 0
                val open = cutter.open() ?: return@collect
                val start = System.nanoTime()
                val draft = read("draft", open)
                // Drafts take at most half of the time, so that a slow phone keeps up with the speaker.
                val took = (System.nanoTime() - start) / 1_000_000 * PhraseCutter.RATE / 1000
                wait = (took * 2).coerceIn(DRAFT_EVERY.toLong(), maxWait).toInt()
                emit(recording.show(draft))
            }
            cutter.open()?.let { recording.settle(read("tail", it)) }
            emit(recording.show("", last = true))
        }
    }

    private fun PhraseCutter.addChecked(samples: FloatArray): List<FloatArray> {
        if (samples.any { it !in -1f..1f }) throw ModelException(ErrorCode.INVALID_INPUT, "Expected mono PCM in [-1, 1]")
        return add(samples)
    }

    private suspend fun read(step: String, phrase: FloatArray): String = withContext(worker) {
        val current = open()
        ensureActive()
        native(ErrorCode.INFERENCE_FAILED) { current.transcribe(phrase) }.also { trace?.invoke(step, phrase.size, it) }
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

    companion object {
        /** Minimum new audio between drafts of the open phrase. */
        const val DRAFT_MS = 600
        private const val DRAFT_EVERY = PhraseCutter.RATE * DRAFT_MS / 1000
    }
}
