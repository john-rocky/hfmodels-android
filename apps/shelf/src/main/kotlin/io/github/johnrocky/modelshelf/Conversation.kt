package io.github.johnrocky.modelshelf

import com.google.ai.edge.litertlm.Channel
import com.google.ai.edge.litertlm.Message
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

enum class TurnPhase { Loading, Thinking, Answering, Answered, Stopped, Error }

data class Timing(val firstSeconds: Double, val tokensPerSecond: Double?, val backend: String)
data class Turn(
    val question: String,
    val phase: TurnPhase = TurnPhase.Loading,
    val reasoning: String = "",
    val text: String = "",
    val thoughtSeconds: Int = 0,
    val timing: Timing? = null,
    val problem: Problem? = null,
) {
    val reasoningOnly: Boolean get() = phase == TurnPhase.Answered && text.isBlank() && reasoning.isNotBlank()
}

data class Conversation(
    val id: Int = 0,
    val draft: String = "",
    val thinkFirst: Boolean = false,
    val photo: Photo? = null,
    val turns: List<Turn> = emptyList(),
    val problem: Problem? = null,
) {
    fun history(): List<Message> = turns.filter { it.phase == TurnPhase.Answered && it.text.isNotBlank() }
        .flatMap { listOf(Message.user(it.question), Message.model(it.text)) }
}

class Dialogue(private val nowMillis: () -> Long = { System.nanoTime() / 1_000_000 }) {
    private val mutable = MutableStateFlow(Conversation())
    val state = mutable.asStateFlow()
    private var started = 0L
    private var first: Long? = null
    private var latest = 0L
    private var tokens = 0
    private var thoughtChannel: Channel? = null
    private var pending = ""

    fun draft(text: String) = mutable.update { it.copy(draft = text) }
    fun thinking(enabled: Boolean) = mutable.update { it.copy(thinkFirst = enabled) }
    fun showProblem(problem: Problem?) = mutable.update { it.copy(problem = problem) }
    fun reset(photo: Photo? = null, question: String = "") = mutable.update {
        Conversation(id = it.id + 1, draft = question, thinkFirst = it.thinkFirst, photo = photo)
    }

    fun begin(question: String) {
        pending = ""
        mutable.update { it.copy(draft = "", turns = it.turns + Turn(question), problem = null) }
    }

    fun generating(thinking: Boolean, channel: Channel? = null) {
        thoughtChannel = channel?.takeIf { it.end.isNotEmpty() }
        pending = ""
        started = nowMillis()
        first = null
        tokens = 0
        edit { it.copy(phase = if (thinking) TurnPhase.Thinking else TurnPhase.Answering) }
    }

    fun tick() = edit { turn ->
        if (turn.phase == TurnPhase.Thinking) turn.copy(thoughtSeconds = elapsed()) else turn
    }

    fun chunk(thought: String, text: String) {
        if (thought.isEmpty() && text.isEmpty()) return
        latest = nowMillis()
        if (first == null) first = latest
        tokens++
        edit { turn ->
            val channel = thoughtChannel
            val combined = pending + text
            val end = channel?.let { combined.indexOf(it.end) } ?: -1
            if (channel != null && end >= 0) {
                val prefix = turn.text + combined.substring(0, end)
                val start = prefix.lastIndexOf(channel.start)
                thoughtChannel = null
                pending = ""
                turn.copy(
                    reasoning = turn.reasoning + thought +
                        if (start < 0) prefix else prefix.substring(start + channel.start.length),
                    text = prefix.take(if (start < 0) 0 else start) + combined.substring(end + channel.end.length),
                    phase = TurnPhase.Answering,
                    thoughtSeconds = elapsed(),
                )
            } else {
                // Hold back a possible partial marker until a later chunk confirms it.
                val tail = channel?.end?.let { marker ->
                    (minOf(marker.length - 1, combined.length) downTo 1)
                        .firstOrNull { combined.endsWith(marker.take(it)) }
                } ?: 0
                pending = combined.takeLast(tail)
                val answer = combined.dropLast(tail)
                val thinking = turn.text.isBlank() && (thought.isNotEmpty() || turn.phase == TurnPhase.Thinking)
                turn.copy(
                    reasoning = turn.reasoning + thought,
                    text = turn.text + answer,
                    phase = if (thinking && answer.isBlank()) TurnPhase.Thinking else TurnPhase.Answering,
                    thoughtSeconds = if (thinking) elapsed() else turn.thoughtSeconds,
                )
            }
        }
    }

    fun finish(backend: String) = edit { turn ->
        val timing = first?.let { at ->
            val rate = if (tokens > 1 && latest > at) (tokens - 1) * 1000.0 / (latest - at) else null
            Timing((at - started) / 1000.0, rate, backend)
        }
        turn.copy(phase = TurnPhase.Answered, text = turn.text + pending, timing = timing)
    }

    fun stopped() = edit { it.copy(phase = TurnPhase.Stopped, text = it.text + pending) }
    fun failed(error: Problem) = edit { it.copy(phase = TurnPhase.Error, text = it.text + pending, problem = error) }

    private fun elapsed(): Int = ((nowMillis() - started) / 1000).toInt()

    private fun edit(change: (Turn) -> Turn) = mutable.update {
        it.copy(turns = it.turns.dropLast(1) + change(it.turns.last()))
    }
}
