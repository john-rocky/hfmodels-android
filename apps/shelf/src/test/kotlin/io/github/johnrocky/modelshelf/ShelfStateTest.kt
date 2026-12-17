package io.github.johnrocky.modelshelf

import com.google.ai.edge.litertlm.Channel
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Message
import io.github.johnrocky.hfmodels.BackendPolicy
import io.github.johnrocky.hfmodels.BindingSource
import io.github.johnrocky.hfmodels.DescriptorOrigin
import io.github.johnrocky.hfmodels.InputKind
import io.github.johnrocky.hfmodels.PreparedModelInfo
import io.github.johnrocky.hfmodels.VerificationLevel
import io.github.johnrocky.hfmodels.litertlm.ChatModel
import io.github.johnrocky.hfmodels.litertlm.ChatSession
import io.github.johnrocky.hfmodels.litertlm.GenerationOptions
import io.github.johnrocky.hfmodels.litertlm.SessionState
import io.github.johnrocky.hfmodels.litertlm.ThinkingInfo
import io.github.johnrocky.hfmodels.litertlm.text
import java.io.File
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class ShelfStateTest {
    @Test fun streamStopAndReplayCompletedTurnsInANewSession() = runTest {
        val fake = FakeModel()
        val holder = ModelHolder { _ -> fake }
        val dialogue = Dialogue { testScheduler.currentTime }
        val firstQuestion = "What is 17 + 25?"
        dialogue.begin(firstQuestion)
        holder.withSession(Task.Talk, 0, emptyList()) { session, _, backend, _ ->
            dialogue.generating(true)
            streamTalk(session, firstQuestion, true, dialogue::chunk)
            dialogue.finish(backend)
        }
        val first = dialogue.state.value.turns.single()
        assertEquals("42", first.text)
        assertEquals(TurnPhase.Answered, first.phase)
        assertEquals(0.1, first.timing!!.firstSeconds, 0.001)
        assertEquals(10.0, first.timing.tokensPerSecond!!, 0.001)
        assertTrue(fake.sessions.single().options.single().enableThinking!!)

        fake.pause = true
        dialogue.begin("Stop this one")
        val stopped = launch {
            try {
                holder.withSession(Task.Talk, 0, emptyList()) { session, _, _, _ ->
                    dialogue.generating(true)
                    streamTalk(session, "Stop this one", true, dialogue::chunk)
                }
            } finally {
                dialogue.stopped()
            }
        }
        runCurrent()
        assertEquals(TurnPhase.Thinking, dialogue.state.value.turns.last().phase)
        stopped.cancelAndJoin()
        assertEquals(TurnPhase.Stopped, dialogue.state.value.turns.last().phase)
        assertEquals(SessionState.CLOSED, fake.sessions[0].state)
        assertFalse(fake.closed)

        fake.pause = false
        val history = dialogue.state.value.history()
        holder.withSession(Task.Talk, 0, history) { session, firstTurn, _, _ ->
            assertTrue(firstTurn)
            streamTalk(session, "Try again", false) { _, _ -> }
        }
        assertEquals(listOf(firstQuestion, "42"), fake.configs.last().initialMessages.map { it.text })
        assertEquals(2, fake.sessions.size)
        assertEquals(false, fake.sessions.last().options.single().enableThinking)
    }

    @Test fun reasoningWithoutTextIsFlaggedAndExcludedFromReplay() {
        var now = 0L
        val dialogue = Dialogue { now }
        dialogue.begin("Think through this question")
        dialogue.generating(true)
        now = 2300L
        dialogue.chunk("First, consider the options.", "")
        dialogue.tick()
        dialogue.finish("CPU")
        val turn = dialogue.state.value.turns.single()
        assertTrue(turn.reasoningOnly)
        assertEquals(2, turn.thoughtSeconds)
        assertEquals("", turn.text)
        assertTrue(dialogue.state.value.history().isEmpty())
    }

    @Test fun switchingReleasesTheModelAndNewLookPhotoReusesIt() = runTest {
        val models = mutableListOf<FakeModel>()
        val holder = ModelHolder { _ ->
            assertTrue(models.lastOrNull()?.closed != false)
            FakeModel().also { models += it }
        }
        suspend fun open(task: Task, id: Int): Boolean =
            holder.withSession(task, id, emptyList()) { _, first, _, _ -> first }

        assertTrue(open(Task.Talk, 0))
        holder.closeOther(Task.Talk)
        assertFalse(models.single().closed)
        holder.closeOther(Task.Look)
        assertTrue(models.single().closed)
        assertTrue(open(Task.Look, 0))
        assertFalse(open(Task.Look, 0))
        assertTrue(open(Task.Look, 1))
        assertEquals(2, models.size)
        val look = models[1]
        assertFalse(look.closed)
        assertEquals(2, look.sessions.size)
        assertEquals(SessionState.CLOSED, look.sessions.first().state)
        assertTrue(look.configs.all { it.samplerConfig?.topK == 1 })
        holder.trim()
        assertTrue(look.closed)
        assertTrue(open(Task.Talk, 0))
        assertEquals(3, models.size)
    }

    @Test fun wallReadsTheRecordedAnswers() {
        val file = File("src/main/assets/wall.json")
        val wall = readWall(file.readText())
        assertEquals(listOf(Task.Look, Task.Talk), wall.map { it.task })
        val sign = wall.first()
        assertEquals("sign.webp", sign.photo?.file)
        assertEquals("Pixel 8a", sign.phone)
        assertEquals("CPU", sign.backend)
        assertTrue(sign.answer.contains("OFF THE GRASS"))
        assertEquals(talkExamples.first(), wall.last().question)
        assertTrue(wall.last().answer.contains("tap"))
        assertEquals("Pixel 8a", wall.last().phone)
        assertThrows(IllegalArgumentException::class.java) {
            readWall(file.readText().replace("Pixel 8a", ""))
        }
    }

    @Test fun movesTextBeforeASplitStrayEndMarkerIntoReasoning() {
        var now = 0L
        val dialogue = Dialogue { now }
        assertFalse(dialogue.state.value.thinkFirst)
        dialogue.begin("Draft a reply")
        dialogue.generating(false, Channel("thought", "<think>", "</think>"))
        dialogue.chunk("", "Here is the draft.")
        dialogue.chunk("", "</thi")
        assertEquals("Here is the draft.", dialogue.state.value.turns.single().text)
        now = 3200L
        dialogue.chunk("", "nk>Here is")
        dialogue.chunk("", " the draft.")
        dialogue.finish("CPU")
        val reply = dialogue.state.value.turns.single()
        assertEquals("Here is the draft.", reply.reasoning)
        assertEquals("Here is the draft.", reply.text)
        assertEquals(3, reply.thoughtSeconds)
        assertEquals(listOf("Draft a reply", "Here is the draft."), dialogue.state.value.history().map { it.text })
    }

    @Test fun leavesAnUnfinishedEndMarkerInTheAnswer() {
        val dialogue = Dialogue()
        dialogue.begin("Show text")
        dialogue.generating(false, Channel("thought", "<think>", "</think>"))
        dialogue.chunk("", "An unfinished tag </th")
        dialogue.finish("CPU")
        assertEquals("An unfinished tag </th", dialogue.state.value.turns.single().text)
    }

    @Test fun rendersHeadingsBulletsAndBoldAcrossLines() {
        val answer = answerMarkdown("# Sign\n- **KEEP  \nOFF** the grass\n1. Stay on the path")
        assertEquals("Sign\n• KEEP\nOFF the grass\n1. Stay on the path", answer.text)
        assertEquals(listOf("Sign", "KEEP\nOFF"), answer.spanStyles.map { answer.text.substring(it.start, it.end) })
    }

    private class FakeModel : ChatModel {
        var closed = false
        var pause = false
        val configs = mutableListOf<ConversationConfig>()
        val sessions = mutableListOf<FakeSession>()
        override val enabledInputs = setOf(InputKind.TEXT, InputKind.IMAGE)
        override val thinking = ThinkingInfo(emptyList(), "fake", null, null, true)
        override val info = PreparedModelInfo(
            repoId = "fake/model",
            commit = "",
            descriptorSha256 = "",
            descriptorOrigin = DescriptorOrigin("fake", "", ""),
            bindingSource = BindingSource.EXPLICIT_REVISION,
            variantId = "",
            profileId = "CPU",
            sdkVersion = "",
            handlerId = "",
            handlerAbi = 1,
            runtime = "",
            runtimeVersion = "",
            declaredInputs = enabledInputs,
            enabledInputs = enabledInputs,
            requestedBackendPolicy = BackendPolicy.Auto,
            components = emptyMap(),
            excludedProfiles = emptyList(),
            fallbackHistory = emptyList(),
            verification = VerificationLevel.UNVERIFIED,
            notes = emptyList(),
            files = emptyMap(),
        )

        override suspend fun createConversation(config: ConversationConfig): ChatSession {
            check(!closed)
            configs += config
            return FakeSession { pause }.also { sessions += it }
        }
        override fun close() { closed = true; sessions.forEach { it.close() } }
        override suspend fun closeAndJoin() = close()
    }

    private class FakeSession(private val pause: () -> Boolean) : ChatSession {
        override var state = SessionState.READY
        val options = mutableListOf<GenerationOptions>()
        override fun stream(contents: Contents, options: GenerationOptions) = stream(Message.user(contents), options)
        override fun stream(message: Message, options: GenerationOptions): Flow<Message> = flow {
            check(state == SessionState.READY)
            this@FakeSession.options += options
            state = SessionState.GENERATING
            if (pause()) awaitCancellation()
            kotlinx.coroutines.delay(100)
            emit(Message.model("4"))
            kotlinx.coroutines.delay(100)
            emit(Message.model("2"))
            state = SessionState.READY
        }
        override fun cancel() { state = SessionState.INVALID }
        override fun close() { state = SessionState.CLOSED }
        override suspend fun closeAndJoin() = close()
    }
}
