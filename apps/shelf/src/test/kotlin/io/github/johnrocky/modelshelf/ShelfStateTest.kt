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
import io.github.johnrocky.hfmodels.mediapipe.SpeechChunk
import io.github.johnrocky.hfmodels.mediapipe.StreamingSpeaker
import io.github.johnrocky.hfmodels.mediapipe.WordTimestamp
import java.io.File
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import io.github.johnrocky.hfmodels.speech.LiveTranscriber
import io.github.johnrocky.hfmodels.speech.LiveTranscript
import kotlinx.coroutines.flow.toList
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

    @Test fun stopFlushesButCancellationDropsWordsAndReleasesCapture() = runTest {
        var captures = 0
        var flushes = 0
        var opens = 0
        val source = AudioSource {
            flow {
                captures++
                try {
                    emit(floatArrayOf(.25f))
                    awaitCancellation()
                } finally {
                    captures--
                }
            }
        }
        val fake = object : LiveTranscriber {
            override val info = FakeModel().info
            override fun close() { opens-- }
            override suspend fun closeAndJoin() = close()
            override suspend fun transcribe(pcm: FloatArray) = error("Expected streaming")
            override fun transcribe(audio: Flow<FloatArray>) = flow {
                var heard = false
                audio.collect { samples ->
                    heard = samples.any { it != 0f }
                    if (heard) emit(LiveTranscript("The", " coast", false))
                }
                flushes++
                emit(LiveTranscript(if (heard) "The coast." else "", "", true))
            }
        }
        val holder = ModelHolder { task ->
            if (task == Task.Listen) {
                assertEquals(0, opens++)
                fake
            } else {
                assertEquals(0, opens)
                FakeModel()
            }
        }
        val listening = Listening(holder, this)
        listening.start(source)
        runCurrent()
        assertEquals(1, captures)
        assertEquals(" coast", listening.state.value.interim)
        assertTrue(listening.state.value.level > 0)
        listening.stop()
        runCurrent()
        assertEquals(0, captures)
        assertEquals("The coast.", listening.state.value.settled)
        assertEquals(ListenPhase.Finished, listening.state.value.phase)
        listening.start(source)
        runCurrent()
        listening.cancel()
        runCurrent()
        assertEquals(0, captures)
        assertEquals(ListenState(), listening.state.value)
        assertEquals(1, flushes)
        listening.start(AudioSource { flow { emit(FloatArray(1600)) } })
        runCurrent()
        assertEquals(ListenState(phase = ListenPhase.Finished), listening.state.value)
        assertEquals(2, flushes)
        holder.withSession(Task.Talk, 0, emptyList()) { _, _, _, _ -> }
        assertEquals(0, opens)
        holder.trim()
    }

    @Test fun exampleProducesConsecutiveBlocksAndShortTail() = runTest {
        val original = FloatArray(3201) { it / 4000f }
        val blocks = SpeechClip(original).chunks().toList()
        assertEquals(listOf(1600, 1600, 1), blocks.map { it.size })
        assertArrayEquals(original, blocks.reduce { a, b -> a + b }, 0f)
    }

    @Test fun onlyTheFirstAudioChunkDecidesWhenPlaybackStarts() = runTest {
        val first = SpeechChunk(FloatArray(8000), 16000, listOf(WordTimestamp("One", .1f, .3f)))
        val second = SpeechChunk(FloatArray(16000), 16000, emptyList())
        suspend fun events(firstMs: Long): List<String> {
            val log = mutableListOf<String>()
            flow {
                emit(first.copy(samples = floatArrayOf()))
                kotlinx.coroutines.delay(firstMs)
                emit(first)
                log += "next"
                kotlinx.coroutines.delay(2000)
                emit(second)
                log += "done"
            }.forPlayback({ testScheduler.currentTime * 1_000_000L }) {
                log += "prepared $it"
            }.collect { log += if (it === first) "one" else "two" }
            return log
        }
        assertEquals(listOf("one", "next", "two", "done"), events(499))
        val buffered = listOf("prepared 1", "next", "prepared 1", "done", "one", "two")
        assertEquals(buffered, events(500))
        assertEquals(buffered, events(1500))
    }

    @Test fun wordHighlightFollowsPlaybackAcrossPausesAndChunks() {
        val words = PlaybackWords()
        assertEquals(-1, words.at(0f))
        words.add(listOf(WordTimestamp("One", .1f, .5f), WordTimestamp("two", .5f, .8f)))
        assertEquals(-1, words.at(.05f))
        assertEquals(0, words.at(.1f))
        assertEquals(1, words.at(.5f))
        assertEquals(-1, words.at(.8f))
        words.add(listOf(WordTimestamp("three", 1.1f, 1.5f)))
        assertEquals(-1, words.at(1f))
        assertEquals(2, words.at(1.2f))
        assertEquals(-1, words.at(1.5f))
    }

    @Test fun stopCancelsSynthesisAndOutputAndKeepsTheEditedText() = runTest {
        var cancelled = false
        var stopped = false
        var closed = false
        val model = object : StreamingSpeaker {
            override val info = FakeModel().info
            override val voices = speakVoices
            override fun synthesize(text: String, voice: String) = flow {
                assertEquals("am_adam", voice)
                assertEquals("One   two.", text)
                try {
                    emit(SpeechChunk(FloatArray(16000), 16000, listOf(
                        WordTimestamp("One", 0f, .3f), WordTimestamp("two.", .4f, .6f))))
                    awaitCancellation()
                } finally {
                    cancelled = true
                }
            }
            override fun close() { closed = true }
            override suspend fun closeAndJoin() = close()
        }
        val holder = ModelHolder { assertEquals(Task.Speak, it); model }
        val speaking = Speaking(holder, this)
        speaking.output = SpeechOutput { chunks, highlight ->
            try {
                for (chunk in chunks) highlight(chunk.wordTimestamps.lastIndex)
            } finally {
                stopped = true
            }
        }
        speaking.edit("One   two.")
        speaking.chooseVoice("am_adam")
        speaking.start()
        runCurrent()
        assertEquals(6..9, speaking.state.value.highlight)
        speaking.stop()
        runCurrent()
        assertTrue(cancelled && stopped)
        assertEquals(SpeakState(text = "One   two.", voice = "am_adam"), speaking.state.value)
        holder.trim()
        assertTrue(closed)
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
