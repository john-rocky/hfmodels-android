package io.github.johnrocky.modelshelf

import android.graphics.BitmapFactory
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.produceState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

data class ShelfView(
    val page: Page,
    val offers: Map<Task, Offer>,
    val wall: List<WallEntry>,
    val storage: Map<Task, Storage>,
    val storageBytes: Long,
    val conversation: Conversation = Conversation(),
    val sheet: Sheet? = null,
    val listen: ListenState = ListenState(),
    val denied: Boolean = false,
    val hasExample: Boolean = false,
    val speak: SpeakState = SpeakState(),
)

data class Actions(
    val navigate: (Page) -> Unit = {},
    val back: () -> Unit = {},
    val visit: (WallEntry) -> Unit = {},
    val show: (SheetKind, Task) -> Unit = { _, _ -> },
    val dismiss: () -> Unit = {},
    val download: (Task) -> Unit = {},
    val cancelDownload: (Task) -> Unit = {},
    val delete: (Task) -> Unit = {},
    val draft: (Task, String) -> Unit = { _, _ -> },
    val think: (Boolean) -> Unit = {},
    val newChat: () -> Unit = {},
    val send: (Task) -> Unit = {},
    val stop: (Task) -> Unit = {},
    val example: (PhotoExample) -> Unit = {},
    val pick: () -> Unit = {},
    val take: () -> Unit = {},
    val chooseExamples: () -> Unit = {},
    val startListening: () -> Unit = {},
    val stopListening: () -> Unit = {},
    val clearTranscript: () -> Unit = {},
    val trySpeech: () -> Unit = {},
    val editText: (String) -> Unit = {},
    val chooseVoice: (String) -> Unit = {},
    val speak: () -> Unit = {},
)

@Composable
fun ShelfApp(app: ShelfApplication, pick: () -> Unit, take: () -> Unit, start: () -> Unit, denied: Boolean) {
    val controller = app.controller
    val page by controller.page.collectAsState()
    val sheet by controller.sheet.collectAsState()
    val storageBytes by controller.storageBytes.collectAsState()
    val talkStore by controller.storage(Task.Talk).collectAsState()
    val lookStore by controller.storage(Task.Look).collectAsState()
    val listenStore by controller.storage(Task.Listen).collectAsState()
    val speakStore by controller.storage(Task.Speak).collectAsState()
    val speak by controller.speaking.state.collectAsState()
    val listen by controller.listening.state.collectAsState()
    val example by produceState<SpeechClip?>(null, page) {
        value = if (page != Page.Listen) null else withContext(Dispatchers.IO) {
            app.assets.open("examples/speech.wav").use { SpeechClip.read(it.readBytes()) }.takeUnless { it.silent }
        }
    }
    val talk by controller.conversation(Task.Talk).collectAsState()
    val look by controller.conversation(Task.Look).collectAsState()
    val actions = remember(controller, pick, take, start, example) {
        Actions(
            controller::open, controller::back,
            visit = { entry ->
                controller.open(Page.valueOf(entry.task.name))
                entry.photo?.let { app.example(it, entry.question) }
                    ?: controller.openTalkExample(entry.question)
            },
            show = controller::show, dismiss = controller::dismiss,
            download = controller::download, cancelDownload = controller::cancelDownload, delete = controller::delete,
            draft = controller::draft, think = controller::think, newChat = controller::newChat,
            send = controller::send, stop = controller::stop,
            startListening = start, stopListening = controller.listening::stop, clearTranscript = controller.listening::clear,
            editText = controller.speaking::edit, chooseVoice = controller.speaking::chooseVoice,
            speak = controller.speaking::start,
            trySpeech = { example?.let { controller.listening.start(it, example = true) } },
            example = { app.example(it) }, pick = pick, take = take, chooseExamples = controller::clearPhoto,
        )
    }
    ShelfTheme {
        ShelfContent(ShelfView(page, app.offers, app.wall, mapOf(
            Task.Talk to talkStore, Task.Look to lookStore, Task.Listen to listenStore, Task.Speak to speakStore),
            storageBytes, when (page) {
                Page.Look -> look
                Page.Talk -> talk
                else -> Conversation()
            }, sheet, listen, denied, example != null, speak), actions)
    }
}

@Composable
fun ShelfContent(view: ShelfView, actions: Actions = Actions()) {
    val colors = MaterialTheme.colorScheme
    val task = view.page.task
    BackHandler(task != null, onBack = actions.back)
    Box(Modifier.fillMaxSize().background(colors.background).safeDrawingPadding().imePadding(),
        contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = ContentWidth).fillMaxWidth().fillMaxSize()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 3.dp),
                verticalAlignment = Alignment.CenterVertically) {
                if (task == null) {
                    Tab("Wall", view.page == Page.Wall) { actions.navigate(Page.Wall) }
                    Tab("Shelf", view.page == Page.Shelf) { actions.navigate(Page.Shelf) }
                } else {
                    val padding = PaddingValues(horizontal = 4.dp)
                    TextButton(
                        actions.back, Modifier.testTag("back").semantics { contentDescription = "Back" },
                        contentPadding = padding,
                    ) { Text("‹  Back") }
                    Box(Modifier.weight(1f))
                    if (task == Task.Talk && view.conversation.turns.isNotEmpty() && !view.conversation.busy) {
                        TextButton(actions.newChat, Modifier.testTag("new_chat"), contentPadding = padding) { Text("New chat") }
                    }
                    if (view.conversation.busy) {
                        TextButton({ actions.stop(task) }, Modifier.testTag("stop"), contentPadding = padding) { Text("Stop") }
                    }
                    TextButton(
                        { actions.show(SheetKind.Code, task) },
                        Modifier.testTag("code"),
                        contentPadding = padding,
                    ) { Text("Use in my app") }
                }
            }
            HorizontalDivider(color = colors.outlineVariant)
            key(view.page) {
                val scroll = rememberScrollState()
                val following = remember(view.conversation.id, view.conversation.turns.size, view.listen.phase == ListenPhase.Loading) {
                    mutableStateOf(true)
                }
                val manualScroll = remember(following, scroll) {
                    object : NestedScrollConnection {
                        override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                            if (source == NestedScrollSource.UserInput && available.y > 0) following.value = false
                            return Offset.Zero
                        }

                        override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                            if (source == NestedScrollSource.UserInput && consumed.y < 0 && !scroll.canScrollForward) {
                                following.value = true
                            }
                            return Offset.Zero
                        }
                    }
                }
                if (task == Task.Listen || (task != null && view.conversation.turns.isNotEmpty())) {
                    LaunchedEffect(scroll, following) {
                        snapshotFlow { scroll.maxValue }.collect { bottom ->
                            if (following.value) scroll.scrollTo(bottom)
                        }
                    }
                }
                Column(
                    Modifier.weight(1f).fillMaxWidth().nestedScroll(manualScroll).verticalScroll(scroll)
                        .testTag("conversation_list").padding(horizontal = 24.dp)
                        .padding(top = 25.dp, bottom = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(20.dp),
                ) {
                    when (view.page) {
                        Page.Speak -> SpeakScreen(view, actions)
                        Page.Listen -> ListenScreen(view, actions)
                        Page.Wall -> WallScreen(view.wall, actions.visit)
                        Page.Shelf -> ShelfScreen(view.offers, view.storage, view.storageBytes, actions)
                        Page.Talk -> TalkScreen(view.conversation, view.storage.getValue(Task.Talk), actions)
                        Page.Look -> LookScreen(view.conversation, view.storage.getValue(Task.Look), actions)
                    }
                }
                if (task != null) {
                    Hairline()
                    when (task) {
                        Task.Listen -> ListenControls(view, actions)
                        Task.Speak -> SpeakControls(view, actions)
                        else -> Composer(task, view.conversation, view.storage.getValue(task), actions)
                    }
                }
            }
        }
    }
    view.sheet?.let { ShelfSheet(it, view.offers.getValue(it.task), view.storage.getValue(it.task), actions) }
}

@Composable
private fun Tab(label: String, active: Boolean, onClick: () -> Unit) {
    TextButton(onClick, Modifier.semantics { role = Role.Tab; selected = active }.testTag("tab_${label.lowercase()}")) {
        Text(label, color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            fontWeight = if (active) FontWeight.Bold else FontWeight.Medium)
    }
}

@Composable
fun ExamplePhoto(example: PhotoExample, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val bitmap = remember(context.assets, example.file) {
        context.assets.open("examples/${example.file}").use { BitmapFactory.decodeStream(it).asImageBitmap() }
    }
    Image(bitmap, example.label, modifier, contentScale = ContentScale.Crop)
}
