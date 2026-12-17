package io.github.johnrocky.modelshelf

import android.app.Application
import android.graphics.BitmapFactory
import android.graphics.Insets
import android.os.Build
import android.view.WindowInsets
import android.content.ClipboardManager
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.unit.Density
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureScreenRoboImage
import io.github.johnrocky.hfmodels.BundledCatalog
import io.github.johnrocky.hfmodels.HfModels
import kotlinx.coroutines.runBlocking
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowBuild

@OptIn(ExperimentalRoborazziApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-port-480dpi", application = Application::class)
class ShelfScreensTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()
    private val assets get() = ui.activity.assets
    private val output get() = File(checkNotNull(System.getProperty("shelf.shots"))).apply { mkdirs() }

    private val offline = Problem(
        "The download couldn’t connect or was interrupted. Connect to the internet and try again to resume.",
        "NETWORK_ERROR",
    )
    private val loadFailed = Problem(
        "The phone couldn’t load or run this model. Close other apps to free memory, then try again.",
        "INITIALIZATION_FAILED",
    )

    @Test fun portraitStates() {
        val base = base()
        val states = cases(base)
        val current = mutableStateOf(base)
        val dark = mutableStateOf(false)
        val scale = mutableStateOf(1f)
        val frame = mutableIntStateOf(0)
        ui.activityRule.scenario.onActivity { it.enableEdgeToEdge() }
        ui.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, scale.value)) {
                key(frame.intValue) { ShelfTheme(dark.value) { ShelfContent(current.value) } }
            }
        }
        for (night in listOf(false, true)) {
            for (font in listOf(1f, 1.5f)) {
                for ((name, view) in states) {
                    if (font > 1 && view.page == Page.Shelf) continue
                    // Remove and recreate the dialog between cases even when the sheet type stays the same.
                    ui.runOnIdle { current.value = view.copy(sheet = null)
                        dark.value = night
                        scale.value = font
                        frame.intValue++ }
                    ui.waitForIdle()
                    ui.runOnIdle { current.value = view }
                    ui.waitForIdle()
                    val theme = if (night) "dark" else "light"
                    val suffix = if (font > 1) "-font-1.5" else ""
                    if (name == "look-follow-up") ui.onNodeWithTag("timing_1").performScrollTo().assertIsDisplayed()
                    if (name == "look-answered") ui.onNodeWithTag("selected_photo").performScrollTo()
                    if (name == "talk-first-run") ui.onNodeWithTag("think_first").assertIsOff()
                    capture("$name-$theme$suffix", 1080, 2400)
                    if (name == "shelf-on-phone") {
                        ui.onNodeWithTag("open_listen").performScrollTo().assertIsDisplayed()
                        capture("shelf-listen-$theme$suffix", 1080, 2400)
                    }
                    if (name == "wall") {
                        ui.onNodeWithTag("wall_talk").performScrollTo().assertIsDisplayed()
                        capture("wall-talk-card-$theme$suffix", 1080, 2400)
                    }
                    if (name.endsWith("code-sheet")) {
                        ui.onNodeWithTag("copy_kotlin").performScrollTo().performClick().assertTextContains("Copied")
                        capture("$name-copied-$theme$suffix", 1080, 2400)
                    }
                    if (name == "talk-answered") {
                        val thought = ui.onNodeWithText("Thought for 3 s").performScrollTo()
                        thought.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Collapsed"))
                        thought.performClick()
                        thought.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Expanded"))
                        ui.onNodeWithText("Add the tens and then the ones.").assertIsDisplayed()
                        capture("talk-thought-expanded-$theme$suffix", 1080, 2400)
                    }
                }
            }
        }
    }

    @Test
    @Config(qualifiers = "w800dp-h360dp-land-480dpi")
    fun landscapeAtDoubleFontCanReachTheAskButton() {
        val base = base()
        val current = mutableStateOf(cases(base).single { it.first == "look-ready" }.second)
        ui.activityRule.scenario.onActivity { it.enableEdgeToEdge() }
        ui.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 2f)) {
                ShelfTheme(false) { ShelfContent(current.value) }
            }
        }
        ui.onNodeWithTag("ask").assertIsDisplayed()
        capture("look-ready-light-landscape-font-2.0", 2400, 1080)
        ui.runOnIdle { current.value = cases(base).single { it.first == "talk-first-run" }.second }
        ui.onNodeWithTag("ask").assertIsDisplayed()
        capture("talk-first-run-light-landscape-font-2.0", 2400, 1080)
    }

    @Test fun packagedSnippetsMatchTheCompiledSources() {
        for (task in Task.entries) {
            val name = "${task.name}Snippet.kt"
            val source = File("src/main/kotlin/io/github/johnrocky/modelshelf/snippets/$name").readText()
            val snippet = assets.open("snippets/$name.txt").bufferedReader().use { it.readText().trimEnd() }
            val imports = source.lineSequence().filter { it.startsWith("import ") }.joinToString("\n")
            val function = source.substringAfter("// snippet:start\n").substringBefore("\n// snippet:end")
            assertEquals("$imports\n\n$function", snippet)
            assertTrue(function.lines().size in 1..25)
            assertTrue(function.lines().all { it.length <= 60 })
            assertTrue(snippet.contains("fromPretrained"))
            assertTrue(snippet.contains("closeAndJoin"))
            if (task == Task.Listen) assertTrue(snippet.contains(task.modelId))
        }
    }

    @Test fun reopeningShelfShowsAStoredPartialWithItsActualBytes() = runBlocking<Unit> {
        val catalog = BundledCatalog.load(ui.activity)
        val offers = catalogOffers(catalog)
        val offer = offers.getValue(Task.Look)
        val file = catalog.defaultBinding(offer.ref.repoId)!!.descriptor.variant(offer.ref.variant)!!.files.single()
        val root = HfModels(ui.activity).use { it.root }
        val dir = root.resolve("blobs").resolve(file.sha256).apply { mkdirs() }
        val partial = dir.resolve("${file.path}.partial")
        val note = dir.resolve("${file.path}.partial.json")
        val previousAbis = Build.SUPPORTED_ABIS
        try {
            ShadowBuild.setSupportedAbis(arrayOf("arm64-v8a"))
            java.io.RandomAccessFile(partial, "rw").use { it.setLength(34_567_890) }
            val url = "https://huggingface.co/${offer.ref.repoId}/resolve/${offer.ref.revision}/${file.path}"
            note.writeText("""{"sha256":"${file.sha256}","source_url":"$url","size_bytes":${file.bytes}}""")
            val local = ShelfModels(ui.activity, catalog, offers, emptyMap()).localStorage(Task.Look)
            assertEquals(34_567_890L, local.bytes)
            assertEquals(file.bytes, local.total)
            val view = base().copy(page = Page.Shelf, storage = base().storage + (Task.Look to local))
            ui.setContent { ShelfTheme(false) { ShelfContent(view) } }
            ui.onNodeWithText("Continue download").performScrollTo().assertIsDisplayed()
            val locale = ui.activity.resources.configuration.locales[0]
            val formatted = java.text.NumberFormat.getIntegerInstance(locale).format(local.bytes)
            ui.onNodeWithText(formatted, substring = true).assertIsDisplayed()
        } finally {
            ShadowBuild.setSupportedAbis(previousAbis)
            partial.delete()
            note.delete()
        }
    }

    @Test fun copyShowsFeedbackAndCopiesTheKotlinImports() {
        val talk = cases(base()).single { it.first == "talk-code-sheet" }.second
        ui.setContent { ShelfTheme(false) { ShelfContent(talk) } }
        val copy = ui.onNodeWithTag("copy_kotlin")
        copy.performScrollTo().performClick().assertTextContains("Copied")
        val clipboard = ui.activity.getSystemService(ClipboardManager::class.java)
        val snippet = clipboard.primaryClip!!.getItemAt(0).text.toString()
        assertTrue(snippet.startsWith("import android.content.Context"))
        assertTrue(snippet.contains("suspend fun talk("))
        ui.mainClock.advanceTimeBy(2_050)
        copy.assertTextContains("Copy")
    }

    @Test fun streamingFollowsTheBottomUntilTheReaderScrollsUp() {
        val base = cases(base()).single { it.first == "talk-streaming" }.second
        val current = mutableStateOf(base)
        ui.setContent { ShelfTheme(false) { ShelfContent(current.value) } }
        val list = ui.onNodeWithTag("conversation_list")
        fun scroll() = list.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].let {
            it.value() to it.maxValue()
        }
        fun stream(lines: Int) = ui.runOnIdle {
            val conversation = base.conversation
            val turn = conversation.turns.single().copy(text = "A line of the answer.\n".repeat(lines))
            current.value = base.copy(conversation = conversation.copy(turns = listOf(turn)))
        }
        stream(70)
        assertTrue(scroll().first > 0)
        assertEquals(scroll().second, scroll().first)
        stream(80)
        assertEquals(scroll().second, scroll().first)
        list.performTouchInput { swipeDown() }
        assertTrue(scroll().first < scroll().second)
        val afterReading = scroll().first
        stream(100)
        assertEquals(afterReading, scroll().first)
    }

    @Test fun listenFollowsNewWordsUntilTheReaderScrollsUp() {
        val base = cases(base()).single { it.first == "listen-listening" }.second
        val current = mutableStateOf(base)
        ui.setContent { ShelfTheme(false) { ShelfContent(current.value) } }
        val list = ui.onNodeWithTag("conversation_list")
        fun scroll() = list.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].let {
            it.value() to it.maxValue()
        }
        fun words(n: Int) = ui.runOnIdle {
            current.value = base.copy(listen = base.listen.copy(settled = "Along the coast.\n".repeat(n)))
        }
        words(60)
        assertTrue(scroll().first > 0)
        words(75)
        assertEquals(scroll().second, scroll().first)
        list.performTouchInput { swipeDown() }
        val paused = scroll().first
        assertTrue(paused < scroll().second)
        words(90)
        assertEquals(paused, scroll().first)
        ui.onNodeWithTag("listen_stop").assertIsDisplayed()
    }

    @Test fun listenOfferAndExampleFollowThePackagedFiles() {
        val view = cases(base()).single { it.first == "listen-empty" }.second
        val offer = view.offers.getValue(Task.Listen)
        assertEquals("mlboydaisuke/parakeet-tdt-0.6b-v3-8s-LiteRT", offer.ref.repoId)
        assertEquals("8s_i8_stateful", offer.ref.variant)
        assertEquals(615_493_136L, offer.bytes)
        assertEquals(listOf("Pixel 11 Pro", "Pixel 8a"), offer.phones)
        assertEquals("CC BY 4.0", offer.licence)
        val clip = assets.open("examples/speech.wav").use { SpeechClip.read(it.readBytes()) }
        val current = mutableStateOf(view.copy(hasExample = !clip.silent))
        ui.setContent { ShelfTheme(false) { ShelfContent(current.value) } }
        if (clip.silent) ui.onNodeWithTag("try_speech").assertDoesNotExist()
        ui.runOnIdle { current.value = view.copy(hasExample = true) }
        ui.onNodeWithTag("try_speech").assertIsDisplayed()
    }

    @Test fun portraitComposerStaysAboveIme() = checkIme(Page.Talk, 800, 300)

    @Test
    @Config(qualifiers = "w800dp-h360dp-land-480dpi")
    fun landscapeComposerStaysAboveIme() = checkIme(Page.Look, 360, 160)

    private fun checkIme(page: Page, heightDp: Int, keyboardDp: Int) {
        val name = if (page == Page.Talk) "talk-think-first-on" else "look-ready"
        val view = cases(base()).single { it.first == name }.second
        ui.activityRule.scenario.onActivity { it.enableEdgeToEdge() }
        ui.setContent { ShelfTheme(false) { ShelfContent(view) } }
        val ask = ui.onNodeWithTag("ask")
        val question = ui.onNodeWithTag("question")
        val previousBottom = ask.getUnclippedBoundsInRoot().bottom.value
        ui.runOnIdle {
            val insets = WindowInsets.Builder().setInsets(WindowInsets.Type.ime(),
                Insets.of(0, 0, 0, keyboardDp * 3)).setVisible(WindowInsets.Type.ime(), true).build()
            ui.activity.window.decorView.dispatchApplyWindowInsets(insets)
        }
        question.assertIsDisplayed()
        ask.assertIsDisplayed()
        assertTrue(ask.getUnclippedBoundsInRoot().bottom.value <= heightDp - keyboardDp)
        assertTrue(ask.getUnclippedBoundsInRoot().bottom.value < previousBottom)
    }

    private fun capture(name: String, width: Int, height: Int) {
        val file = output.resolve("$name.png")
        captureScreenRoboImage(file)
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        assertEquals("$name width", width, bounds.outWidth)
        assertEquals("$name height", height, bounds.outHeight)
    }

    private fun base() = ShelfView(
        Page.Wall, catalogOffers(BundledCatalog.load(ui.activity)),
        readWall(assets.open("wall.json").bufferedReader().use { it.readText() }),
        Task.entries.associateWith { Storage() }, 0,
    )

    private fun cases(base: ShelfView): List<Pair<String, ShelfView>> = buildList {
        val talk = base.copy(page = Page.Talk)
        val look = base.copy(page = Page.Look)
        val shelf = base.copy(page = Page.Shelf)
        val talkPrompt = "What is 17 + 25? Answer briefly."
        val lookPrompt = "What does this sign say?"
        val downloaded = Task.entries.associateWith { Storage(onPhone = true) }
        val downloading = Storage(bytes = 614_532_096, total = base.offers.getValue(Task.Talk).bytes, downloading = true)
        val photo = Photo(
            assets.open("examples/sign.webp").use { BitmapFactory.decodeStream(it) }, byteArrayOf(), "Grass sign",
        )
        val lookInput = Conversation(draft = lookPrompt, photo = photo)
        val talkInput = Conversation(draft = talkPrompt)
        val thinking = Turn(talkPrompt, TurnPhase.Thinking, "Add the tens and then the ones.", thoughtSeconds = 3)
        val reply = thinking.copy(phase = TurnPhase.Answered, text = "42.", timing = Timing(0.71, 17.2, "CPU"))
        val lookReply = Turn(lookPrompt, TurnPhase.Answered, text = base.wall.first().answer,
            timing = Timing(1.23, 12.8, "CPU"))
        fun addTalk(name: String, conversation: Conversation = talkInput, storage: Map<Task, Storage> = downloaded, sheet: SheetKind? = null) {
            add("talk-$name" to talk.copy(conversation = conversation, storage = storage,
                sheet = sheet?.let { Sheet(it, Task.Talk) }))
        }
        fun addLook(name: String, conversation: Conversation = lookInput, storage: Map<Task, Storage> = downloaded, sheet: SheetKind? = null) {
            add("look-$name" to look.copy(conversation = conversation, storage = storage,
                sheet = sheet?.let { Sheet(it, Task.Look) }))
        }

        add("wall" to base)
        add("shelf-first-run" to shelf)
        add("shelf-download-sheet" to shelf.copy(sheet = Sheet(SheetKind.Download, Task.Talk)))
        add("shelf-downloading" to shelf.copy(storage = base.storage + (Task.Talk to downloading)))
        val partial = downloading.copy(downloading = false)
        val pausedShelf = shelf.copy(storage = base.storage + (Task.Talk to partial), storageBytes = partial.bytes)
        add("shelf-partial" to pausedShelf)
        add("shelf-continue-sheet" to pausedShelf.copy(sheet = Sheet(SheetKind.Download, Task.Talk)))
        val shelfReady = shelf.copy(storage = downloaded, storageBytes = base.offers.values.sumOf { it.bytes })
        add("shelf-on-phone" to shelfReady)
        add("shelf-delete-confirmation" to shelfReady.copy(sheet = Sheet(SheetKind.Delete, Task.Look)))
        add("shelf-error" to shelf.copy(storage = base.storage + (Task.Talk to Storage(problem = offline))))

        val listen = base.copy(page = Page.Listen, storage = downloaded)
        val words = "I’ll take the train on Friday."
        add("listen-empty" to listen)
        add("listen-listening" to listen.copy(listen = ListenState(ListenPhase.Listening,
            words, " Meet me by the station", level = .58f)))
        add("listen-finished" to listen.copy(listen = ListenState(ListenPhase.Finished,
            "$words Meet me by the station at noon.")))
        add("listen-denied" to listen.copy(denied = true))
        add("listen-heard-nothing" to listen.copy(listen = ListenState(ListenPhase.Finished)))
        add("listen-code-sheet" to listen.copy(sheet = Sheet(SheetKind.Code, Task.Listen)))

        val speak = base.copy(page = Page.Speak, storage = downloaded)
        add("speak-ready" to speak)
        add("speak-preparing" to speak.copy(speak = SpeakState(SpeakPhase.Preparing, progress = .5f)))
        add("speak-playing" to speak.copy(speak = SpeakState(SpeakPhase.Playing, highlight = 4..10)))
        add("speak-code-sheet" to speak.copy(sheet = Sheet(SheetKind.Code, Task.Speak)))

        addTalk("first-run", Conversation(), storage = base.storage)
        addTalk("think-first-on", talkInput.copy(thinkFirst = true))
        addTalk("download-sheet", storage = base.storage, sheet = SheetKind.Download)
        addTalk("downloading", storage = base.storage + (Task.Talk to downloading))
        addTalk("loading", Conversation(turns = listOf(Turn(talkPrompt))))
        addTalk("ready")
        addTalk("thinking", Conversation(thinkFirst = true, turns = listOf(thinking)))
        addTalk("streaming", Conversation(turns = listOf(reply.copy(phase = TurnPhase.Answering, text = "The answer is", timing = null))))
        addTalk("answered", Conversation(turns = listOf(reply)))
        addTalk("reasoning-only", Conversation(turns = listOf(reply.copy(text = ""))))
        addTalk("stopped", Conversation(thinkFirst = true, turns = listOf(thinking.copy(phase = TurnPhase.Stopped))))
        addTalk("stopped-answering", Conversation(turns = listOf(
            Turn(talkPrompt, TurnPhase.Stopped, text = "Add 17 and 25."),
        )))
        addTalk("error", Conversation(turns = listOf(Turn(talkPrompt, TurnPhase.Error, problem = loadFailed))))
        addTalk("code-sheet", sheet = SheetKind.Code)

        addLook("first-run", Conversation(), base.storage)
        addLook("download-sheet", storage = base.storage, sheet = SheetKind.Download)
        addLook("downloading", storage = base.storage + (Task.Look to downloading.copy(total = base.offers.getValue(Task.Look).bytes)))
        addLook("loading", lookInput.copy(draft = "", turns = listOf(Turn(lookPrompt))))
        addLook("ready")
        addLook("streaming", lookInput.copy(draft = "", turns = listOf(lookReply.copy(phase = TurnPhase.Answering,
            text = "The sign says Please KEEP", timing = null))))
        addLook("answered", lookInput.copy(draft = "", turns = listOf(lookReply)))
        addLook("follow-up", lookInput.copy(draft = "", turns = listOf(lookReply,
            Turn("Why is it there?", TurnPhase.Answered, text = "To protect the lawn by keeping people off it.",
                timing = Timing(0.45, 15.2, "CPU")))))
        addLook("stopped", lookInput.copy(draft = "", turns = listOf(lookReply.copy(phase = TurnPhase.Stopped,
            text = "The sign says", timing = null))))
        addLook("error", lookInput.copy(draft = "", turns = listOf(Turn(lookPrompt, TurnPhase.Error, problem = loadFailed))))
        addLook("code-sheet", sheet = SheetKind.Code)
    }
}
