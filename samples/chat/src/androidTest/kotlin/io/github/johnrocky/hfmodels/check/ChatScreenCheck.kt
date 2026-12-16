package io.github.johnrocky.hfmodels.check

import android.graphics.Bitmap
import android.os.SystemClock
import android.util.Log
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.RadioGroup
import android.widget.TextView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.johnrocky.hfmodels.samples.chat.MainActivity
import io.github.johnrocky.hfmodels.samples.chat.R
import java.io.File
import org.json.JSONObject
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Drives the chat screen's Load, Send and Stop controls. Run this class with AndroidJUnitRunner.
 *
 * Arguments: model (Hub id), backend (auto, cpu or gpu), prompts (separated by |), think (true or
 * false when the box is shown), expect (text the first complete answer must contain), and hold_ms
 * (time on screen after each answer, default 4000).
 *
 * With stop_after_first=true, the check sends a counting prompt after the first complete answer
 * and presses Stop while the model is replying: when text appears, or after STOP_AFTER_MS when the
 * model is still reasoning (the screen shows no text then). The next requested prompt uses the
 * screen's new conversation on the same loaded model. Supply at least two prompts for this path.
 *
 * Screenshots go in the target app's external files directory under screens/. The status, answer
 * and timing shown by the app are logged in RESULT lines under hfmodels-check.
 */
@RunWith(AndroidJUnit4::class)
class ChatScreenCheck {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val args = InstrumentationRegistry.getArguments()
    private val runId = System.currentTimeMillis()

    @Test fun loadAndChat() {
        val model = args.getString("model") ?: "litert-community/Qwen2.5-1.5B-Instruct"
        var completed = false
        try {
            val backend = when (args.getString("backend") ?: "auto") {
                "auto" -> R.id.auto
                "cpu" -> R.id.cpu
                "gpu" -> R.id.gpu
                else -> error("backend must be auto, cpu or gpu")
            }
            val stopAfterFirst = args.getString("stop_after_first")?.toBooleanStrict() ?: false
            val prompts = args.getString("prompts")?.split('|')?.map(String::trim)
                ?: if (stopAfterFirst) listOf(DEFAULT_PROMPT, DEFAULT_PROMPT) else listOf(DEFAULT_PROMPT)
            require(prompts.none(String::isBlank)) { "prompts must be nonblank" }
            require(!stopAfterFirst || prompts.size >= 2) { "stop_after_first needs at least two prompts" }
            val think = args.getString("think")?.toBooleanStrict()
            val expect = args.getString("expect") ?: if (args.containsKey("prompts")) null else "42"
            val holdMs = args.getString("hold_ms")?.toLong() ?: 4_000L
            require(holdMs >= 0) { "hold_ms must be nonnegative" }

            ActivityScenario.launch(MainActivity::class.java).use { screen ->
                screen.onActivity { activity ->
                    activity.setShowWhenLocked(true)
                    activity.setTurnScreenOn(true)
                    activity.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    activity.findViewById<EditText>(R.id.model_id).setText(model)
                    activity.findViewById<RadioGroup>(R.id.backend).check(backend)
                    activity.findViewById<Button>(R.id.load).performClick()
                }
                val ready = waitFor(screen) { it.sendEnabled || it.loadEnabled }
                result("ready", ready.sendEnabled, ready, capture = ready.sendEnabled)
                screen.onActivity { activity ->
                    val box = activity.findViewById<CheckBox>(R.id.think)
                    if (think != null && box.visibility == View.VISIBLE) box.isChecked = think
                }
                for ((index, prompt) in prompts.withIndex()) {
                    val replyStart = sendPrompt(screen, prompt)
                    val end = waitFor(screen) { it.sendEnabled && !it.stopEnabled }
                    val reply = end.reply(replyStart)
                    val matches = index != 0 || expect == null || reply.answer.contains(expect)
                    val answered = end.sendEnabled && !end.stopEnabled && reply.answer.isNotBlank() && reply.timing.isNotEmpty()
                    result("answer_${index + 1}", answered && matches, end, reply)
                    SystemClock.sleep(holdMs)
                    if (index == 0 && stopAfterFirst) stopReply(screen)
                }
            }
            completed = true
        } finally {
            Log.i(TAG, "RESULT ok=$completed model=${JSONObject.quote(model)}")
        }
    }

    private fun stopReply(screen: ActivityScenario<MainActivity>) {
        val replyStart = sendPrompt(screen, "Count from 1 to 400, separated by commas, with no other text.")
        var pressed = false
        val start = SystemClock.elapsedRealtime()
        val deadline = SystemClock.elapsedRealtime() + TIMEOUT_MS
        do {
            var ended = false
            screen.onActivity { activity ->
                val stop = activity.findViewById<Button>(R.id.stop)
                ended = !stop.isEnabled
                val transcript = activity.findViewById<TextView>(R.id.transcript).text
                val replying = transcript.length > replyStart || SystemClock.elapsedRealtime() - start > STOP_AFTER_MS
                if (!ended && replying) pressed = stop.performClick()
            }
            if (pressed || ended) break
            SystemClock.sleep(20)
        } while (SystemClock.elapsedRealtime() < deadline)
        val end = if (pressed) waitFor(screen) { it.sendEnabled && !it.stopEnabled } else snapshot(screen)
        val reply = end.reply(replyStart)
        result("stop", pressed && end.sendEnabled && !end.stopEnabled && reply.timing.isEmpty(), end, reply)
    }

    private fun sendPrompt(screen: ActivityScenario<MainActivity>, prompt: String): Int {
        var replyStart = 0
        screen.onActivity { activity ->
            val transcript = activity.findViewById<TextView>(R.id.transcript)
            val send = activity.findViewById<Button>(R.id.send)
            check(send.isEnabled) { "Send is disabled" }
            replyStart = transcript.length() + "You: $prompt\nModel: ".length
            activity.findViewById<EditText>(R.id.prompt).setText(prompt)
            check(send.performClick()) { "Send has no click listener" }
        }
        return replyStart
    }

    private fun waitFor(screen: ActivityScenario<MainActivity>, done: (Screen) -> Boolean): Screen {
        val deadline = SystemClock.elapsedRealtime() + TIMEOUT_MS
        var state = snapshot(screen)
        while (!done(state) && SystemClock.elapsedRealtime() < deadline) {
            SystemClock.sleep(50)
            state = snapshot(screen)
        }
        return state
    }

    private fun snapshot(screen: ActivityScenario<MainActivity>): Screen {
        lateinit var state: Screen
        screen.onActivity { activity ->
            state = Screen(
                status = activity.findViewById<TextView>(R.id.status).text.toString(),
                transcript = activity.findViewById<TextView>(R.id.transcript).text.toString(),
                sendEnabled = activity.findViewById<Button>(R.id.send).isEnabled,
                stopEnabled = activity.findViewById<Button>(R.id.stop).isEnabled,
                loadEnabled = activity.findViewById<Button>(R.id.load).isEnabled,
            )
        }
        return state
    }

    private fun result(step: String, passed: Boolean, screen: Screen, reply: Reply = Reply("", ""), capture: Boolean = true) {
        val screenshot = runCatching { if (capture) saveScreenshot(step) else null }
        val ok = passed && screenshot.isSuccess
        Log.i(TAG, "RESULT step=$step ok=$ok status=${JSONObject.quote(screen.status)} " +
            "answer=${JSONObject.quote(reply.answer)} timing=${JSONObject.quote(reply.timing)} " +
            "screenshot=${JSONObject.quote(screenshot.getOrNull()?.absolutePath.orEmpty())}" +
            (screenshot.exceptionOrNull()?.let { " error=${JSONObject.quote(it.toString())}" } ?: ""))
        check(ok) { "$step failed: ${screen.status}; ${reply.answer}; ${screenshot.exceptionOrNull() ?: reply.timing}" }
    }

    private fun saveScreenshot(step: String): File {
        instrumentation.waitForIdleSync()
        SystemClock.sleep(FRAME_MS) // the last text change is set on the views before it is drawn
        val external = checkNotNull(instrumentation.targetContext.getExternalFilesDir(null))
        val dir = File(external, "screens")
        check(dir.isDirectory || dir.mkdirs()) { "Could not create $dir" }
        val png = File(dir, "$runId-$step.png")
        val bitmap = checkNotNull(instrumentation.uiAutomation.takeScreenshot()) { "Could not capture the screen" }
        try {
            png.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        } finally {
            bitmap.recycle()
        }
        return png
    }

    private data class Reply(val answer: String, val timing: String)

    private data class Screen(
        val status: String,
        val transcript: String,
        val sendEnabled: Boolean,
        val stopEnabled: Boolean,
        val loadEnabled: Boolean,
    ) {
        fun reply(start: Int): Reply {
            val text = transcript.drop(start).trimEnd()
            val timing = TIMING.find(text)
            val answer = text.take(timing?.range?.first ?: text.length).replace(REASONING, "").trimEnd()
            return Reply(answer, timing?.groupValues?.get(1).orEmpty())
        }
    }

    private companion object {
        const val TAG = "hfmodels-check"
        const val DEFAULT_PROMPT = "What is 17 + 25? Answer briefly."
        const val TIMEOUT_MS = 600_000L
        const val STOP_AFTER_MS = 5_000L
        const val FRAME_MS = 500L
        val TIMING = Regex("""(?:^|\n)(\[(?:first token |no text · )[^\n]*])$""")
        val REASONING = Regex("""\n?\[\d+ characters of reasoning kept out of the answer]$""")
    }
}
