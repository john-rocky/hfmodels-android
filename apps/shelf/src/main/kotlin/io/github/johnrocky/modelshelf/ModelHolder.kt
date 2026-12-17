package io.github.johnrocky.modelshelf

import com.google.ai.edge.litertlm.Channel
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Message
import com.google.ai.edge.litertlm.SamplerConfig
import java.io.File
import io.github.johnrocky.hfmodels.PreparedModel
import io.github.johnrocky.hfmodels.mediapipe.StreamingSpeaker
import io.github.johnrocky.hfmodels.speech.LiveTranscriber
import kotlinx.coroutines.Dispatchers
import io.github.johnrocky.hfmodels.litertlm.ChatModel
import io.github.johnrocky.hfmodels.litertlm.ChatSession
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** One model slot and one session, held until switching tasks, deleting the model or going to background. */
class ModelHolder(private val prepare: suspend (Task) -> PreparedModel) {
    private class Open(val task: Task, val model: PreparedModel) {
        var conversationId: Int? = null
        var session: ChatSession? = null
    }

    private val lock = Mutex()
    private var open: Open? = null
    var onLifecycle: ((ModelTransition) -> Unit)? = null

    private suspend fun load(task: Task): Open {
        if (open?.task != task) closeModel()
        return open ?: Open(task, measure(task, "load") { prepare(task) }).also { open = it }
    }

    internal suspend fun withTranscriber(run: suspend (LiveTranscriber) -> Unit) = lock.withLock {
        run(load(Task.Listen).model as LiveTranscriber)
    }

    internal suspend fun withSpeaker(run: suspend (StreamingSpeaker) -> Unit) = lock.withLock {
        run(load(Task.Speak).model as StreamingSpeaker)
    }

    suspend fun <T> withSession(
        task: Task,
        conversationId: Int,
        history: List<Message>,
        run: suspend (ChatSession, firstTurn: Boolean, backend: String, Channel?) -> T,
    ): T = lock.withLock {
        val active = load(task)
        val chat = active.model as ChatModel
        try {
            val first = active.session == null || active.conversationId != conversationId
            if (first) {
                closeSession(active)
                active.conversationId = conversationId
                val sampler = if (task == Task.Look) SamplerConfig(topK = 1, topP = 0.95, temperature = 1.0) else null
                val config = ConversationConfig(initialMessages = history, samplerConfig = sampler)
                active.session = chat.createConversation(config)
            }
            val backend = active.model.info.components["language"]?.initialized?.name
                ?: active.model.info.profileId
            val thoughtChannel = chat.thinking.channels.firstOrNull { it.channelName == "thought" }
            run(checkNotNull(active.session), first, backend, thoughtChannel)
        } catch (failure: Exception) {
            closeSession(active)
            throw failure
        }
    }

    suspend fun closeOther(task: Task) = lock.withLock { if (open?.task != task) closeModel() }
    suspend fun closeFor(task: Task) = lock.withLock { if (open?.task == task) closeModel() }
    suspend fun trim() = lock.withLock { closeModel() }

    private suspend fun closeModel() {
        val active = open ?: return
        withContext(NonCancellable) {
            measure(active.task, "close") { active.model.closeAndJoin() }
            open = null
        }
    }

    private suspend fun <T> measure(task: Task, operation: String, block: suspend () -> T): T {
        val report = onLifecycle ?: return block()
        val before = memAvailable()
        val start = System.nanoTime()
        var ok = false
        try {
            return block().also { ok = true }
        } finally {
            val seconds = (System.nanoTime() - start) / 1e9
            report(ModelTransition(task, operation, seconds, before, memAvailable(), ok))
        }
    }

    private suspend fun memAvailable(): Long? = withContext(NonCancellable + Dispatchers.IO) {
        try {
            File("/proc/meminfo").useLines { lines ->
                lines.firstOrNull { it.startsWith("MemAvailable:") }
                    ?.substringAfter(':')?.trim()?.substringBefore(' ')?.toLongOrNull()
            }
        } catch (_: java.io.IOException) { null }
    }

    private suspend fun closeSession(active: Open) {
        val session = active.session ?: return
        withContext(NonCancellable) {
            active.session = null
            session.closeAndJoin()
        }
    }
}


data class ModelTransition(
    val task: Task,
    val operation: String,
    val seconds: Double,
    val memBeforeKiB: Long?,
    val memAfterKiB: Long?,
    val ok: Boolean,
)
