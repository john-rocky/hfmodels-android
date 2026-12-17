package io.github.johnrocky.modelshelf

import android.content.Intent
import android.graphics.Bitmap
import android.util.Log
import android.view.WindowInsets
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.johnrocky.hfmodels.mediapipe.SpeechChunk
import io.github.johnrocky.modelshelf.snippets.listen
import kotlin.math.sqrt
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import io.github.johnrocky.modelshelf.snippets.look
import io.github.johnrocky.modelshelf.snippets.talk
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ShelfDeviceCheck {
    @get:Rule val ui = createEmptyComposeRule()
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val app get() = instrumentation.targetContext.applicationContext as ShelfApplication
    private val args get() = InstrumentationRegistry.getArguments()
    private val transitions = CopyOnWriteArrayList<ModelTransition>()
    private lateinit var scenario: ActivityScenario<MainActivity>

    @Test fun shelfWorksOnThisPhone() = onThisPhone { talkBackend, lookBackend ->
        checkTalk()
        checkCode()
        checkLook()
        checkSwitchBack()
        runBlocking { app.models.holder.trim() }
        checkSnippets(talkBackend, lookBackend)
        checkListen()
        checkSpeak()
    }

    /** Stop a turn, ask again, many times: `-e stop_cycles 25`. Skipped without the argument. */
    @Test fun askingAgainAfterStopWorksEveryTime() {
        val cycles = args.getString("stop_cycles")?.toInt() ?: 0
        assumeTrue("pass -e stop_cycles N", cycles > 0)
        onThisPhone { _, _ -> checkStopCycles(cycles) }
    }

    /** Every example the app offers, many times: `-e example_runs 6`. The answers are for reading. */
    @Test fun exampleAnswersForReading() {
        val runs = args.getString("example_runs")?.toInt() ?: 0
        assumeTrue("pass -e example_runs N", runs > 0)
        onThisPhone { _, _ ->
            for (task in listOf(Task.Look, Task.Talk)) {
                instrumentation.runOnMainSync { app.controller.download(task) }
                ui.waitUntil(20 * 60 * 1000L) { app.controller.storage(task).value.onPhone }
            }
            // A new load every third run: answers can differ between loads as well as between conversations.
            repeat(runs) { run ->
                if (run % 3 == 0) runBlocking { app.models.holder.trim() }
                for ((file, _, question) in photoExamples) {
                    val before = current(Task.Look).id
                    app.example(photoExamples.single { it.file == file }, question)
                    ui.waitUntil(20_000L) { current(Task.Look).id != before }
                    logExample(Task.Look, run, file, question)
                }
            }
            repeat(runs) { run ->
                for (question in talkExamples) {
                    val before = current(Task.Talk).id
                    app.controller.openTalkExample(question)
                    ui.waitUntil(20_000L) { current(Task.Talk).id != before }
                    logExample(Task.Talk, run, "-", question)
                }
            }
        }
    }

    private fun logExample(task: Task, run: Int, file: String, question: String) {
        instrumentation.runOnMainSync { app.controller.send(task) }
        Log.i(TAG, "RESULT step=example run=$run photo=$file question=$question answer=" + answer(task, 0).replace("\n", "\\n"))
    }

    private fun onThisPhone(checks: (talkBackend: String, lookBackend: String) -> Unit) {
        val intent = Intent(instrumentation.targetContext, MainActivity::class.java).putExtra("deviceCheck", true)
        val talkBackend = args.getString("talk_backend") ?: "cpu"
        val lookBackend = args.getString("look_backend") ?: "cpu"
        checkBackend(talkBackend)
        checkBackend(lookBackend)
        intent.putExtra("talk_backend", talkBackend).putExtra("look_backend", lookBackend)
        for (extra in listOf("variant", "talk_variant")) args.getString(extra)?.let { intent.putExtra(extra, it) }

        ActivityScenario.launch<MainActivity>(intent).use { activity ->
            scenario = activity
            app.models.holder.onLifecycle = { transition ->
                transitions += transition
                Log.i(TAG, "RESULT step=${transition.operation} task=${transition.task} " +
                    "variant=${app.offers.getValue(transition.task).ref.variant} ok=${transition.ok} " +
                    "seconds=${transition.seconds} MemAvailableBeforeKiB=${transition.memBeforeKiB} " +
                    "MemAvailableAfterKiB=${transition.memAfterKiB}")
            }
            try {
                checks(talkBackend, lookBackend)
            } finally {
                runBlocking { app.models.holder.trim() }
                app.models.holder.onLifecycle = null
            }
        }
    }

    private fun checkTalk() {
        step("wall") { await("wall_look") }
        step("wall_talk_card", "wall_talk") {}
        step("talk_open") {
            click("wall_talk")
            ui.onNodeWithTag("think_first").assertIsOff()
        }
        step("talk_think_off", "timing_0") {
            question("What is 17 + 25? Answer briefly.")
            askAfterConsent()
            answer(Task.Talk, 0).also { assertTrue(Regex("\\b42\\b").containsMatchIn(it)) }
        }
        step("talk_recreate", "timing_0") {
            scenario.recreate()
            answer(Task.Talk, 0).also { assertTrue(Regex("\\b42\\b").containsMatchIn(it)) }
        }
        step("talk_think_on", "timing_1") {
            click("think_first", scroll = false)
            question("What is 9 + 8? Answer briefly.")
            tapAsk()
            answer(Task.Talk, 1).also { assertTrue(Regex("\\b17\\b").containsMatchIn(it)) }
        }
        step("talk_stop_while_thinking", "stopped") {
            question("Find all primes below 600. Work through several methods and check each result.")
            tapAsk()
            waitForTurn(Task.Talk, 2) { it.phase == TurnPhase.Thinking && it.reasoning.isNotBlank() }
            click("stop", scroll = false)
            waitForTurn(Task.Talk, 2) { it.phase == TurnPhase.Stopped }.reasoning
        }
        step("talk_stop_while_answering") {
            click("think_first", scroll = false)
            question("List the numbers 1 to 200 in order, one per line, followed by their squares.")
            tapAsk()
            waitForTurn(Task.Talk, 3) { it.phase == TurnPhase.Answering && it.text.isNotBlank() }
            click("stop", scroll = false)
            waitForTurn(Task.Talk, 3) { it.phase == TurnPhase.Stopped }.text
        }
        step("talk_landlord", "timing_0") {
            click("new_chat", scroll = false)
            click("talk_example_0")
            tapAsk()
            answer(Task.Talk, 0).also { assertTrue(Regex("tap|drip|leak", RegexOption.IGNORE_CASE).containsMatchIn(it)) }
        }
    }

    private fun checkStopCycles(cycles: Int) {
        step("wall") { await("wall_look") }
        click("wall_talk")
        question("What is 17 + 25? Answer briefly.")
        askAfterConsent()
        answer(Task.Talk, 0)
        repeat(cycles) { cycle ->
            val turn = 1 + cycle * 2
            step("cycle_${cycle}_stop_while_thinking") {
                click("think_first", scroll = false)
                question("Find all primes below 600. Work through several methods and check each result.")
                tapAsk()
                waitForTurn(Task.Talk, turn) { it.phase == TurnPhase.Thinking && it.reasoning.isNotBlank() }
                click("stop", scroll = false)
                waitForTurn(Task.Talk, turn) { it.phase == TurnPhase.Stopped }.reasoning
            }
            step("cycle_${cycle}_stop_while_answering") {
                click("think_first", scroll = false)
                question("List the numbers 1 to 200 in order, one per line, followed by their squares.")
                tapAsk()
                waitForTurn(Task.Talk, turn + 1) { it.phase == TurnPhase.Answering && it.text.isNotBlank() }
                click("stop", scroll = false)
                waitForTurn(Task.Talk, turn + 1) { it.phase == TurnPhase.Stopped }.text
            }
        }
    }

    private fun checkCode() {
        step("talk_code") {
            click("code", scroll = false)
            await("copy_kotlin")
        }
        ui.onNodeWithText("Close").performClick()
        ui.waitUntil(10_000L) { !exists("copy_kotlin") }
    }

    private fun checkLook() {
        step("look_open") {
            click("back", scroll = false)
            click("wall_look")
            await("selected_photo")
        }
        val firstSign = step("look_sign", "timing_0") {
            askAfterConsent()
            answer(Task.Look, 0).also(::assertSign)
        }
        step("look_follow_up", "timing_1") {
            question("What should people avoid doing here?")
            tapAsk()
            answer(Task.Look, 1).also { assertTrue(it.contains("grass", ignoreCase = true)) }
        }
        step("look_chess", "timing_0") {
            changePhoto("example_object")
            tapAsk()
            answer(Task.Look, 0).also { assertTrue(it.contains("chess", ignoreCase = true)) }
        }
        step("look_sign_again", "timing_0") {
            changePhoto("example_sign")
            tapAsk()
            answer(Task.Look, 0).also {
                // The wording may differ between two CPU runs; nothing of the chess conversation may show.
                assertSign(it)
                assertTrue(!it.contains("chess", ignoreCase = true))
                Log.i(TAG, "RESULT step=look_sign_again same_as_first=${it == firstSign}")
                assertEquals(listOf("load"), operations(Task.Look))
            }
        }
    }

    private fun checkSwitchBack() {
        step("shelf") {
            click("back", scroll = false)
            click("tab_shelf", scroll = false)
            await("open_talk")
        }
        step("switch_back_to_talk", "timing_1") {
            click("open_talk")
            question("What is 3 + 4? Answer briefly.")
            tapAsk()
            answer(Task.Talk, 1).also {
                assertTrue(Regex("\\b7\\b").containsMatchIn(it))
                assertEquals(listOf("load", "close", "load"), operations(Task.Talk))
                assertEquals(listOf("load", "close"), operations(Task.Look))
            }
        }
        step("switch_back_to_look", "timing_0") {
            click("back", scroll = false)
            click("tab_wall", scroll = false)
            val previousId = current(Task.Look).id
            click("wall_look")
            ui.waitUntil(120_000L) { current(Task.Look).id != previousId }
            await("selected_photo")
            tapAsk()
            answer(Task.Look, 0).also {
                assertSign(it)
                assertEquals(listOf("load", "close", "load"), operations(Task.Look))
                assertEquals(listOf("load", "close", "load", "close"), operations(Task.Talk))
            }
        }
    }

    private fun checkSnippets(talkBackend: String, lookBackend: String) {
        step("talk_snippet") {
            val offer = app.offers.getValue(Task.Talk)
            val text = StringBuilder()
            runBlocking {
                withTimeout(30 * 60 * 1000L) {
                    talk(app, offer.ref, "What is 17 + 25? Answer briefly.",
                        checkBackend(talkBackend)) { text.append(it) }
                }
            }
            text.toString().also { assertTrue(Regex("\\b42\\b").containsMatchIn(it)) }
        }
        step("look_snippet") {
            val offer = app.offers.getValue(Task.Look)
            val photo = current(Task.Look).photo!!.jpeg
            val text = StringBuilder()
            runBlocking {
                withTimeout(30 * 60 * 1000L) {
                    look(app, offer.ref, photo, photoExamples.first().question,
                        checkBackend(lookBackend)) { text.append(it) }
                }
            }
            text.toString().also(::assertSign)
        }
    }

    /** -e fixtures DIR with at least one 16 kHz mono PCM16 speech WAV. A real bundled
     * example also works when the argument is omitted. No permission or speaker needed. */
    private fun checkListen() {
        val wav = args.getString("fixtures")?.let { dir ->
            File(dir).listFiles().orEmpty().filter { it.extension.equals("wav", true) }
                .maxByOrNull { it.length() } ?: error("No speech WAV in $dir")
        }
        val clip = SpeechClip.read(wav?.readBytes() ?: app.assets.open("examples/speech.wav").use { it.readBytes() })
        if (wav == null && clip.silent) {
            Log.i(TAG, "RESULT step=listen skipped=placeholder supply=-e_fixtures_DIR")
            return
        }
        check(!clip.silent)
        val listening = app.controller.listening
        fun waitFor(condition: (ListenState) -> Boolean) {
            ui.waitUntil(180_000L) {
                val state = listening.state.value
                check(state.problem == null) { "Listen error: ${state.problem}" }
                condition(state)
            }
        }
        fun input(source: AudioSource) = scenario.onActivity { it.checkInput = source }
        fun begin() {
            click("listen_start", scroll = false)
            waitFor { it.phase == ListenPhase.Listening }
        }
        fun live(): String {
            waitFor { it.phase == ListenPhase.Listening && (it.settled + it.interim).isNotBlank() }
            return listening.state.value.let { it.settled + it.interim }
        }
        // Keep the stream open past the first update, even with a very short example.
        val continuous = AudioSource { flow { while (true) emitAll(clip.chunks()) } }
        step("listen_open") {
            click("back", scroll = false)
            click("tab_shelf", scroll = false)
            click("open_listen")
            if (exists("listen_download")) {
                click("listen_download", scroll = false)
                click("confirm_download")
            }
            ui.waitUntil(30 * 60 * 1000L) {
                check(!exists("error"))
                exists("listen_start")
            }
        }
        step("listen_code", "copy_kotlin") { click("code", scroll = false); await("copy_kotlin") }
        ui.onNodeWithText("Close").performClick()
        ui.waitUntil(10_000) { !exists("copy_kotlin") }
        input(continuous)
        step("listen_start") { begin() }
        step("listen_live", "transcript") { live() }
        step("listen_stop", "transcript") {
            click("listen_stop", scroll = false)
            waitFor { it.phase == ListenPhase.Finished }
            listening.state.value.settled.also { check(it.isNotBlank()) }
        }
        step("listen_copy") { click("copy_transcript", scroll = false) }
        step("listen_clear") {
            click("clear_transcript", scroll = false)
            check(!exists("transcript"))
        }
        step("listen_restart") { begin() }
        val cancelled = step("listen_before_cancel", "transcript") { live() }
        step("listen_cancel") {
            click("back", scroll = false)
            waitFor { it == ListenState() }
        }
        // Back alone keeps the prepared model in its slot. Probe it with known silence
        // before changing tasks, so an intervening model unload cannot hide a leak.
        input(SpeechClip(FloatArray(16_000)))
        step("listen_after_cancel") {
            click("open_listen")
            check(!exists("transcript"))
            begin()
            ui.waitUntil(180_000L) {
                val state = listening.state.value
                check(state.problem == null && state.settled.isEmpty() && state.interim.isEmpty()) {
                    "Unexpected text or error after cancelling '$cancelled': $state"
                }
                state.phase == ListenPhase.Finished
            }
            await("heard_nothing")
            assertEquals(listOf("load"), operations(Task.Listen))
        }
        step("listen_to_talk", "timing_0") {
            click("back", scroll = false)
            click("open_talk")
            click("new_chat", scroll = false)
            question("What is 5 + 6? Answer briefly.")
            tapAsk()
            answer(Task.Talk, 0).also {
                check(it.isNotBlank())
                assertEquals(listOf("load", "close"), operations(Task.Listen))
            }
        }
        input(clip)
        val full = step("listen_back", "transcript") {
            click("back", scroll = false)
            click("open_listen")
            begin()
            waitFor { it.phase == ListenPhase.Finished }
            assertEquals(listOf("load", "close", "load"), operations(Task.Listen))
            listening.state.value.settled.also { check(it.isNotBlank()) }
        }
        runBlocking { app.models.holder.trim() }
        step("listen_snippet") {
            var result = ""
            runBlocking {
                withTimeout(180_000L) {
                    listen(app, app.offers.getValue(Task.Listen).ref, clip.chunks()) {
                        if (it.isLast) result = it.settled
                    }
                }
            }
            assertEquals(full, result)
            result
        }
    }

    private fun checkSpeak() {
        step("speak_open") {
            click("back", scroll = false)
            click("tab_shelf", scroll = false)
            click("open_speak")
            if (exists("speak_download")) {
                click("speak_download", scroll = false)
                click("confirm_download")
            }
            ui.waitUntil(30 * 60 * 1000L) {
                check(!exists("error"))
                exists("speak_start")
            }
            ui.onNodeWithText(speakExample).assertIsDisplayed()
        }
        step("speak_code", "copy_kotlin") { click("code", scroll = false); await("copy_kotlin") }
        ui.onNodeWithText("Close").performClick()
        ui.waitUntil(10_000) { !exists("copy_kotlin") }

        val speaking = app.controller.speaking
        val samples = CopyOnWriteArrayList<SpeechChunk>()
        fun waitFor(condition: (SpeakState) -> Boolean) {
            ui.waitUntil(180_000L) {
                val state = speaking.state.value
                check(state.problem == null) { "Read to me error: ${state.problem}" }
                condition(state)
            }
        }
        // Collect what would reach the track without ever opening an audio output.
        val original = speaking.output
        scenario.onActivity {
            speaking.output = SpeechOutput { chunks, _ ->
                for (chunk in chunks) samples += chunk
            }
        }
        try {
            step("speak_load") {
                click("speak_start", scroll = false)
                waitFor { it.phase == SpeakPhase.Preparing }
                assertEquals(listOf("load"), operations(Task.Speak))
            }
            step("speak_samples") {
                waitFor { !it.busy }
                check(samples.size > 1) { "Expected a streaming example" }
                val frames = samples.sumOf { it.samples.size }
                val rate = samples.first().sampleRateHz
                check(rate > 0 && samples.all { it.sampleRateHz == rate })
                val seconds = frames.toDouble() / rate
                val finite = samples.all { chunk -> chunk.samples.all { it.isFinite() } }
                val rms = sqrt(samples.sumOf { chunk -> chunk.samples.sumOf { it.toDouble() * it } } / frames)
                val words = samples.sumOf { it.wordTimestamps.size }
                val expected = speakExample.split(" ").size
                Log.i(TAG, "RESULT step=speak_audio chunks=${samples.size} rate=$rate audio_s=$seconds " +
                    "rms=$rms finite=$finite words=$words of=$expected")
                check(finite && rms > 0.005 && seconds > 1)
                check(words == 0 || words == expected)
            }
            step("speak_stop") {
                samples.clear()
                click("voice_am_adam")
                click("speak_start", scroll = false)
                // The example has two chunks. The first is either buffered or already at the output.
                waitFor { it.busy && (it.progress != null || samples.isNotEmpty()) }
                click("speak_stop", scroll = false)
                waitFor { !it.busy }
                check(speaking.state.value.highlight == null)
            }
            step("speak_close") {
                runBlocking { withTimeout(180_000L) { app.models.holder.trim() } }
                assertEquals(listOf("load", "close"), operations(Task.Speak))
                check(samples.size <= 1)
            }
        } finally {
            scenario.onActivity {
                speaking.stop()
                speaking.output = original
            }
        }
    }

    private fun assertSign(text: String) {
        assertTrue(Regex("\\bKEEP\\s+OFF\\b", RegexOption.IGNORE_CASE).containsMatchIn(
            answerMarkdown(text).text,
        ))
    }

    private fun operations(task: Task) = transitions.filter { it.task == task && it.ok }.map { it.operation }

    private fun changePhoto(tag: String) {
        click("change_photo")
        click(tag)
        await("selected_photo")
    }

    /**
     * The keyboard slides in after the question is typed and moves the bar above it; Compose's idle wait does not cover
     * that. Wait until the button stands still, then tap once. `-e settle false` taps at once, and says where the tap went.
     */
    private fun tapAsk() {
        if (args.getString("settle") != "false") {
            var last = askBounds()
            var since = System.nanoTime()
            ui.waitUntil(10_000L) {
                val now = askBounds()
                if (now != last) { last = now; since = System.nanoTime() }
                System.nanoTime() - since > 400_000_000L
            }
        }
        val turns = { Task.entries.sumOf { current(it).turns.size } }
        val before = turns()
        val at = askBounds()
        click("ask", scroll = false)
        val sent = { turns() > before || exists("confirm_download") }
        try {
            ui.waitUntil(3_000L) { sent() }
        } catch (missed: ComposeTimeoutException) {
            Log.e(TAG, "MISSED_TAP tappedCentre=${at.center} buttonBefore=$at buttonNow=${askBounds()} " +
                "keyboard=${keyboardShown()} enabled=${askEnabled()}")
            if (args.getString("settle") != "false") throw missed
            click("ask", scroll = false)
            ui.waitUntil(3_000L) { sent() }
            Log.e(TAG, "MISSED_TAP second tap sent it")
        }
    }

    private fun askBounds() = ui.onNodeWithTag("ask").fetchSemanticsNode().boundsInWindow
    private fun askEnabled() = SemanticsProperties.Disabled !in ui.onNodeWithTag("ask").fetchSemanticsNode().config
    private fun keyboardShown(): Boolean {
        var shown = false
        scenario.onActivity { shown = it.window.decorView.rootWindowInsets?.isVisible(WindowInsets.Type.ime()) == true }
        return shown
    }

    private fun askAfterConsent() {
        tapAsk()
        if (exists("confirm_download")) click("confirm_download")
    }

    private fun current(task: Task) = app.controller.conversation(task).value

    private fun waitForTurn(task: Task, index: Int, ready: (Turn) -> Boolean): Turn {
        // Only the first turn can include a download.
        val limit = if (index == 0) 30 * 60 * 1000L else 3 * 60 * 1000L
        try {
            ui.waitUntil(limit) {
                val turn = current(task).turns.getOrNull(index)
                check(turn?.phase != TurnPhase.Error && !exists("error")) {
                    "Shelf reported an error: ${turn?.problem ?: app.controller.storage(task).value.problem}"
                }
                turn != null && ready(turn)
            }
        } catch (timeout: ComposeTimeoutException) {
            logStall(task, index)
            throw timeout
        }
        return current(task).turns[index]
    }

    /** What the app was doing when a turn did not get where the check waited for it. */
    private fun logStall(task: Task, index: Int) {
        val now = current(task)
        Log.e(TAG, "STALL waitingForTurn=$index turns=${now.turns.size} thinkFirst=${now.thinkFirst} " +
            "draft=${now.draft.length} last=${now.turns.lastOrNull()?.let { "${it.phase} reasoning=${it.reasoning.length} text=${it.text.length}" }}")
        for ((thread, stack) in Thread.getAllStackTraces()) {
            Log.e(TAG, "STALL thread=${thread.name} state=${thread.state} " + stack.take(14).joinToString(" < "))
        }
        File("/proc/self/task").listFiles().orEmpty().forEach { entry ->
            val stat = runCatching { File(entry, "stat").readText().trim() }.getOrNull() ?: return@forEach
            val fields = stat.substringAfterLast(") ").split(" ")
            Log.e(TAG, "STALL native=${stat.substringAfter("(").substringBeforeLast(")")} state=${fields[0]} utime=${fields[11]}")
        }
    }

    private fun answer(task: Task, index: Int) = waitForTurn(task, index) { it.phase == TurnPhase.Answered }.text

    private fun question(text: String) = ui.onNodeWithTag("question").performTextReplacement(text)
    private fun click(tag: String, scroll: Boolean = true) {
        val node = ui.onNodeWithTag(tag)
        if (scroll) node.performScrollTo()
        node.performClick()
    }
    private fun exists(tag: String) = ui.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
    private fun await(tag: String) = ui.waitUntil(120_000L) { exists(tag) }

    private fun <T> step(name: String, drawnTag: String? = null, action: () -> T): T {
        val start = System.nanoTime()
        try {
            val result = action()
            val seconds = (System.nanoTime() - start) / 1e9
            drawnTag?.let { ui.onNodeWithTag(it).performScrollTo().assertIsDisplayed() }
            screenshot(name)
            val answer = (result as? String)?.replace("\\", "\\\\")?.replace("\n", "\\n")
            Log.i(TAG, "RESULT step=$name ok=true seconds=$seconds" +
                if (answer == null) "" else " answer=$answer")
            return result
        } catch (error: Throwable) {
            Log.e(TAG, "RESULT step=$name ok=false ${error.message}")
            throw error
        }
    }

    private fun screenshot(name: String) {
        ui.waitForIdle()
        val frame = CountDownLatch(1)
        scenario.onActivity { activity ->
            val view = activity.window.decorView
            view.postOnAnimation { view.postOnAnimation { frame.countDown() } }
        }
        check(frame.await(5, TimeUnit.SECONDS)) { "No final frame for $name" }
        instrumentation.waitForIdleSync()
        val dir = checkNotNull(instrumentation.targetContext.getExternalFilesDir("device-check"))
        val image = checkNotNull(instrumentation.uiAutomation.takeScreenshot())
        try {
            File(dir, "$name.png").outputStream().use { check(image.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        } finally {
            image.recycle()
        }
    }

    private companion object {
        const val TAG = "hfmodels-check"
    }
}
