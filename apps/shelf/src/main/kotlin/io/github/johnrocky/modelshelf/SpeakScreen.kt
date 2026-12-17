package io.github.johnrocky.modelshelf

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.unit.dp

@Composable
internal fun SpeakScreen(view: ShelfView, actions: Actions) {
    TaskHeading(Task.Speak)
    val state = view.speak
    StorageStatus(view.storage.getValue(Task.Speak), Task.Speak, actions, showIdle = false)
    state.problem?.let { ProblemText(it) }
    if (state.busy) {
        val colors = MaterialTheme.colorScheme
        Text(buildAnnotatedString {
            append(state.text)
            state.highlight?.let {
                addStyle(SpanStyle(color = colors.onPrimary, background = colors.primary), it.first, it.last + 1)
            }
        }, Modifier.fillMaxWidth().testTag("speak_passage"), style = MaterialTheme.typography.titleLarge)
    } else {
        OutlinedTextField(state.text, actions.editText, Modifier.fillMaxWidth().testTag("speak_text"),
            label = { Text("Text to read") }, minLines = 4, maxLines = 10)
    }
    Column {
        Quiet("Voice")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            for (voice in speakVoices) {
                FilterChip(selected = state.voice == voice, onClick = { actions.chooseVoice(voice) },
                    label = { Text(voice) }, enabled = !state.busy, modifier = Modifier.testTag("voice_$voice"))
            }
        }
    }
}

@Composable
internal fun SpeakControls(view: ShelfView, actions: Actions) {
    val state = view.speak
    val storage = view.storage.getValue(Task.Speak)
    val focus = LocalFocusManager.current
    Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        when (state.phase) {
            SpeakPhase.Loading -> Quiet("Loading the model…")
            SpeakPhase.Preparing -> {
                Quiet("Preparing the voice…", Modifier.testTag("speak_preparing"))
                val progress = state.progress
                if (progress != null && progress > 0f) LinearProgressIndicator({ progress }, Modifier.fillMaxWidth())
                else LinearProgressIndicator(Modifier.fillMaxWidth())
            }
            else -> Unit
        }
        val button = Modifier.fillMaxWidth().heightIn(min = 60.dp)
        when {
            state.busy -> Button({ actions.stop(Task.Speak) }, button.testTag("speak_stop"), shape = ControlShape) {
                Text("Stop", style = MaterialTheme.typography.titleMedium)
            }
            !storage.onPhone -> Button({ actions.show(SheetKind.Download, Task.Speak) },
                button.testTag("speak_download"), enabled = !storage.downloading && !storage.deleting, shape = ControlShape) {
                Text(storage.downloadLabel, style = MaterialTheme.typography.titleMedium)
            }
            else -> Button({ focus.clearFocus(); actions.speak() }, button.testTag("speak_start"),
                enabled = !storage.deleting && state.text.isNotBlank(), shape = ControlShape) {
                Text("Speak", style = MaterialTheme.typography.titleMedium)
            }
        }
    }
}
