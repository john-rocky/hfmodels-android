package io.github.johnrocky.modelshelf

import io.github.johnrocky.hfmodels.LoadEvent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.cancelAndJoin

enum class Page { Wall, Shelf, Talk, Look, Listen, Speak;
    val task: Task? get() = when (this) {
        Talk -> Task.Talk
        Listen -> Task.Listen
        Speak -> Task.Speak
        Look -> Task.Look
        else -> null
    }
}

enum class SheetKind { Download, Code, Delete }
data class Sheet(val kind: SheetKind, val task: Task, val askAfterDownload: Boolean = false)
data class Storage(
    val onPhone: Boolean = false,
    val bytes: Long = 0,
    val total: Long = 0,
    val downloading: Boolean = false,
    val verifying: Boolean = false,
    val deleting: Boolean = false,
    val problem: Problem? = null,
) {
    val canContinue: Boolean get() = !onPhone && bytes > 0
}

class ShelfController(private val models: ShelfModels, private val scope: CoroutineScope) {
    internal val speaking = Speaking(models.holder, scope)
    internal val listening = Listening(models.holder, scope)
    private val navigation = MutableStateFlow(Page.Wall)
    val page = navigation.asStateFlow()
    private var backPage = Page.Wall
    private var visit = 0
    private val overlay = MutableStateFlow<Sheet?>(null)
    val sheet = overlay.asStateFlow()
    private val store = Task.entries.associateWith { MutableStateFlow(Storage()) }
    private val space = MutableStateFlow(0L)
    val storageBytes = space.asStateFlow()
    private val dialogues = Task.entries.associateWith { Dialogue() }
    private val transfers = mutableMapOf<Task, Job>()
    private val turns = mutableMapOf<Task, Job>()

    fun storage(task: Task) = store.getValue(task).asStateFlow()
    fun conversation(task: Task) = dialogues.getValue(task).state

    init {
        Task.entries.forEach { task ->
            scope.launch {
                val state = store.getValue(task)
                val initial = state.value
                try {
                    val local = models.localStorage(task)
                    if (state.value === initial) state.value = local
                } catch (error: Exception) {
                    if (error is CancellationException) throw error
                    if (state.value === initial) state.value = Storage(problem = problemOf(error))
                }
            }
        }
        scope.launch { countStorage() }
    }

    fun open(page: Page) {
        if (page != Page.Listen) listening.cancel()
        if (page != Page.Speak) speaking.stop()
        visit++
        overlay.value = null
        page.task?.let { task ->
            if (navigation.value.task == null) backPage = navigation.value
            Task.entries.filter { it != task }.forEach(::stop)
            scope.launch {
                try {
                    models.holder.closeOther(task)
                } catch (error: Exception) {
                    if (error is CancellationException) throw error
                    dialogues.getValue(task).showProblem(problemOf(error))
                }
            }
        }
        navigation.value = page
    }

    fun back() = if (overlay.value != null) dismiss() else open(backPage)
    fun dismiss() { overlay.value = null }
    fun show(kind: SheetKind, task: Task) {
        if (task == Task.Listen) listening.cancel()
        if (task == Task.Speak) speaking.stop()
        overlay.value = Sheet(kind, task)
    }

    fun draft(task: Task, text: String) = dialogues.getValue(task).draft(text)
    fun think(enabled: Boolean) = dialogues.getValue(Task.Talk).thinking(enabled)
    fun newChat() = dialogues.getValue(Task.Talk).reset()
    fun openTalkExample(question: String) {
        scope.launch {
            turns[Task.Talk]?.cancelAndJoin()
            dialogues.getValue(Task.Talk).reset(question = question)
        }
    }
    fun clearPhoto() = dialogues.getValue(Task.Look).reset()
    suspend fun photo(value: Photo, question: String) {
        turns[Task.Look]?.cancelAndJoin()
        dialogues.getValue(Task.Look).reset(value, question)
    }
    fun photoProblem() = dialogues.getValue(Task.Look).showProblem(
        Problem("The photo couldn’t be opened. Pick another image or take a new one."),
    )

    fun download(task: Task) {
        val askAfter = overlay.value?.let { it.task == task && it.askAfterDownload } == true
        val requested = dialogues.getValue(task).state.value
        val requestedVisit = visit
        dismiss()
        val state = store.getValue(task)
        if (transfers[task]?.isCompleted == false || state.value.deleting || state.value.onPhone) return
        state.value = state.value.copy(downloading = true, problem = null)
        transfers[task] = scope.launch {
            try {
                models.download(task) { event ->
                    state.value = when (event) {
                        is LoadEvent.DownloadStarted -> state.value.copy(total = event.totalBytes)
                        is LoadEvent.Downloading -> Storage(downloading = true, bytes = event.bytes, total = event.totalBytes)
                        LoadEvent.Verifying -> state.value.copy(verifying = true)
                        else -> state.value
                    }
                }
                state.value = Storage(onPhone = true)
                val current = dialogues.getValue(task).state.value
                if (askAfter && requestedVisit == visit && navigation.value.task == task &&
                    requested.id == current.id && requested.draft == current.draft) send(task)
            } catch (cancelled: CancellationException) {
                withContext(NonCancellable) { state.value = localAfterDownload(task) }
                throw cancelled
            } catch (error: Exception) {
                val problem = problemOf(error, downloading = true)
                state.value = localAfterDownload(task).copy(problem = problem)
            }
            countStorage()
        }.also { job ->
            job.invokeOnCompletion {
                if (job.isCancelled) scope.launch { countStorage() }
            }
        }
    }

    fun cancelDownload(task: Task) {
        transfers[task]?.cancel()
    }

    fun delete(task: Task) {
        dismiss()
        val state = store.getValue(task)
        if (!state.value.onPhone || state.value.deleting) return
        stop(task)
        if (task == Task.Listen) listening.clear()
        state.value = state.value.copy(deleting = true)
        scope.launch {
            try {
                models.delete(task)
                state.value = Storage()
                countStorage()
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                state.value = Storage(onPhone = true, problem = problemOf(error))
            }
        }
    }

    fun send(task: Task) {
        require(task == Task.Talk || task == Task.Look)
        val dialogue = dialogues.getValue(task)
        val before = dialogue.state.value
        val prompt = before.draft.trim()
        val storage = store.getValue(task).value
        if (prompt.isEmpty() || turns[task]?.isCompleted == false || storage.downloading || storage.deleting) return
        if (task == Task.Look && before.photo == null) return
        if (!storage.onPhone) {
            overlay.value = Sheet(SheetKind.Download, task, askAfterDownload = true)
            return
        }
        dialogue.begin(prompt)
        turns[task] = scope.launch {
            try {
                models.holder.withSession(task, before.id, if (task == Task.Talk) before.history() else emptyList()) { session, first, backend, thoughtChannel ->
                    dialogue.generating(task == Task.Talk && before.thinkFirst, thoughtChannel)
                    coroutineScope {
                        val timer = launch {
                            while (true) {
                                delay(250)
                                dialogue.tick()
                            }
                        }
                        try {
                            when (task) {
                                Task.Listen, Task.Speak -> error("Expected a chat task")
                                Task.Talk -> streamTalk(session, prompt, before.thinkFirst, dialogue::chunk)
                                Task.Look -> {
                                    val history = if (first) before.turns.filter { it.phase == TurnPhase.Answered && it.text.isNotBlank() }
                                        .joinToString("\n") { "Question: ${it.question}\nAnswer: ${it.text}" } else ""
                                    val question = if (history.isBlank()) prompt else "$history\nFollow-up question: $prompt"
                                    streamLook(session, question, if (first) requireNotNull(before.photo).jpeg else null, dialogue::chunk)
                                }
                            }
                        } finally {
                            timer.cancel()
                        }
                    }
                    dialogue.finish(backend)
                }
            } catch (cancelled: CancellationException) {
                dialogue.stopped()
                throw cancelled
            } catch (error: Exception) {
                dialogue.failed(problemOf(error))
            }
        }
    }

    fun stop(task: Task) {
        when (task) {
            Task.Listen -> listening.cancel()
            Task.Speak -> speaking.stop()
            else -> turns[task]?.cancel()
        }
    }

    fun trim() {
        visit++
        Task.entries.forEach(::stop)
        scope.launch {
            try {
                models.holder.trim()
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                navigation.value.task?.let { dialogues.getValue(it).showProblem(problemOf(error)) }
            }
        }
    }

    private suspend fun localAfterDownload(task: Task): Storage = try {
        models.localStorage(task)
    } catch (error: Exception) {
        if (error is CancellationException) throw error
        Storage()
    }

    private suspend fun countStorage() { space.value = models.storageBytes() }
}
