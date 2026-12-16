package io.github.johnrocky.hfmodels.check

import android.os.Build
import android.os.SystemClock
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.ConversationConfig
import io.github.johnrocky.hfmodels.BackendKind
import io.github.johnrocky.hfmodels.BackendPolicy
import io.github.johnrocky.hfmodels.HfModels
import io.github.johnrocky.hfmodels.LoadEvent
import io.github.johnrocky.hfmodels.LoadOptions
import io.github.johnrocky.hfmodels.ModelException
import io.github.johnrocky.hfmodels.ModelRef
import io.github.johnrocky.hfmodels.Tasks
import io.github.johnrocky.hfmodels.litertlm.SessionState
import io.github.johnrocky.hfmodels.litertlm.text
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Drop-in device check for any app that uses hfmodels. It proves, on the connected phone and in the
 * app's own process, what the integration promises: the id loads (download, or the copy you pushed),
 * one fixed prompt streams a correct answer, Stop reaches the native side, the same prompt passes
 * again on a new conversation of the loaded model, and release returns.
 *
 * Install into an app:
 *   1. copy this file to app/src/androidTest/kotlin/ChatDeviceCheck.kt (keep the package line);
 *   2. app/build.gradle.kts:
 *        android { defaultConfig { testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner" } }
 *        dependencies { androidTestImplementation("androidx.test:runner:1.7.0"); androidTestImplementation("androidx.test.ext:junit:1.3.0") }
 *   3. run it against the model id the app uses (the default is a catalogued model):
 *        export ANDROID_SERIAL=<serial>
 *        ./gradlew :app:connectedDebugAndroidTest \
 *          -Pandroid.testInstrumentationRunnerArguments.class=io.github.johnrocky.hfmodels.check.ChatDeviceCheck \
 *          -Pandroid.testInstrumentationRunnerArguments.model=litert-community/gemma-4-E2B-it-litert-lm
 *        adb logcat -d -s hfmodels-check | grep RESULT
 *   The last line is `RESULT ok=true ...` when every step passed; the gradle task fails otherwise.
 *   Other arguments: backend=cpu|gpu (default: the descriptor's default profile), variant (default: the descriptor's
 *   default variant), prompt, expect, log_thought=true (the answer's reasoning, in `THOUGHT` lines of up to 800 characters).
 * The model file lands in the app's private files dir, where the app's own load will find it.
 */
@RunWith(AndroidJUnit4::class)
class ChatDeviceCheck {
    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext
    private val args = InstrumentationRegistry.getArguments()
    private val modelId = args.getString("model") ?: "litert-community/Qwen2.5-1.5B-Instruct"
    private val variant: String? = args.getString("variant")
    private val prompt = args.getString("prompt") ?: "What is 17 + 25? Answer briefly."
    private val expect = args.getString("expect") ?: "42"
    private val logThought = args.getString("log_thought") == "true"
    private val policy = when (args.getString("backend")) { "cpu" -> BackendPolicy.Require(BackendKind.CPU); "gpu" -> BackendPolicy.Require(BackendKind.GPU); else -> BackendPolicy.Auto }

    @Test fun loadAnswerStopRelease(): Unit = runBlocking {
        val failures = ArrayList<String>()
        fun step(name: String, ok: Boolean, values: String) {
            if (!ok) failures += name
            Log.i(TAG, "RESULT step=$name ok=$ok model=$modelId $values")
        }
        val models = HfModels(ctx)
        val t0 = SystemClock.elapsedRealtime()
        val model = try {
            var last: LoadEvent? = null
            models.fromPretrained(ModelRef(modelId, variant = variant), Tasks.Chat, LoadOptions(backendPolicy = policy)) { last = it }.also {
                step("load", true, "variant=${it.info.variantId} profile=${it.info.profileId} initialized=${it.info.components.map { c -> "${c.key}=${c.value.initialized}" }} thinking=${it.thinking.source} load_ms=${SystemClock.elapsedRealtime() - t0} last_event=${last?.javaClass?.simpleName}")
            }
        } catch (e: ModelException) {
            step("load", false, "error=${e.code} reason=${q(e.reason)} load_ms=${SystemClock.elapsedRealtime() - t0}")
            Log.i(TAG, "RESULT ok=false model=$modelId failed=$failures device=${Build.MODEL} build=${Build.DISPLAY}")
            assertTrue("load failed: ${e.code}: ${e.reason}", false)
            return@runBlocking
        }
        try {
            val config = ConversationConfig(systemInstruction = Contents.of("You are a helpful assistant."))

            // Both turns must stream the expected answer and keep reasoning out of the text.
            suspend fun checkAnswer(name: String) {
                val session = model.createConversation(config)
                val answer = StringBuilder()
                val thought = StringBuilder()
                var chunks = 0
                var thoughtChunks = 0
                var first = -1L
                val start = SystemClock.elapsedRealtime()
                try {
                    withTimeout(600_000) {
                        session.stream(Contents.of(prompt)).collect { message ->
                            if (chunks++ == 0) first = SystemClock.elapsedRealtime() - start
                            answer.append(message.text)
                            message.channels.values.firstOrNull()?.let { thought.append(it); thoughtChunks++ }
                        }
                    }
                    val markers = model.thinking.channels.flatMap { listOf(it.start, it.end) }.map { it.trim() }.filter { it.isNotEmpty() }
                    val ok = answer.contains(expect) && chunks > 1 && markers.none { answer.contains(it) } &&
                        (!model.thinking.reasonsByDefault || thought.isNotBlank())
                    step(name, ok, "expect=${q(expect)} chunks=$chunks thought_chunks=$thoughtChunks first_chunk_ms=$first total_ms=${SystemClock.elapsedRealtime() - start} state=${session.state} thought_chars=${thought.length} reply=${q(answer.toString())}")
                    if (logThought) thought.toString().chunked(800).forEachIndexed { i, part ->
                        Log.i(TAG, "THOUGHT part=${i + 1} text=${part.replace("\\", "\\\\").replace("\n", "\\n")}")
                    }
                } catch (e: ModelException) {
                    step(name, false, "error=${e.code} reason=${q(e.reason)}")
                } finally {
                    session.closeAndJoin()
                }
            }

            checkAnswer("answer")

            // Stop: cancel the collecting coroutine mid-reply; chunks must stop and the session becomes INVALID.
            val s2 = model.createConversation(config)
            var n = 0
            val job = launch(Dispatchers.Default) { runCatching { s2.stream(Contents.of("Count from 1 to 400, separated by commas, with no other text.")).collect { n++ } } }
            val stopped = try {
                withTimeout(120_000) { while (n < 5) delay(20) }
                job.cancelAndJoin()
                val at = n; delay(500)
                n == at && s2.state == SessionState.INVALID
            } catch (e: Throwable) { job.cancelAndJoin(); false }
            step("stop", stopped, "chunks_at_stop=$n state=${s2.state}")
            s2.closeAndJoin()
            checkAnswer("again")
        } finally {
            // Release: closeAndJoin must return (10 s cap inside the SDK).
            val t2 = SystemClock.elapsedRealtime()
            model.closeAndJoin(); models.closeAndJoin()
            val ms = SystemClock.elapsedRealtime() - t2
            step("release", ms < 10_000, "close_ms=$ms")
            Log.i(TAG, "RESULT ok=${failures.isEmpty()} model=$modelId failed=$failures sdk=${model.info.sdkVersion} runtime=${model.info.runtime} ${model.info.runtimeVersion} device=${Build.MODEL} build=${Build.DISPLAY}")
        }
        assertTrue("failed steps: $failures (adb logcat -d -s hfmodels-check)", failures.isEmpty())
    }

    private fun q(s: String) = "\"" + s.take(160).replace("\n", " ").replace("\"", "'") + "\""

    private companion object { const val TAG = "hfmodels-check" }
}
