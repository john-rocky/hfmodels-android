package io.github.johnrocky.modelshelf

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp

@Composable
internal fun ListenScreen(view: ShelfView, actions: Actions) {
    TaskHeading(Task.Listen)
    val state = view.listen
    val storage = view.storage.getValue(Task.Listen)
    val colors = MaterialTheme.colorScheme
    StorageStatus(storage, Task.Listen, actions, showIdle = false)
    state.problem?.let { ProblemText(it) }
    when (state.phase) {
        ListenPhase.Ready -> {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("English, Spanish, French, German and 21 more European languages",
                    style = MaterialTheme.typography.bodyLarge)
                if (view.hasExample && !storage.downloading && !storage.deleting) {
                    Hairline()
                    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).clickable(role = Role.Button) {
                        if (storage.onPhone) actions.trySpeech() else actions.show(SheetKind.Download, Task.Listen)
                    }.testTag("try_speech"), verticalAlignment = Alignment.CenterVertically) {
                        Text("Try the example", Modifier.weight(1f), color = colors.primary,
                            style = MaterialTheme.typography.titleMedium)
                        Text("→", color = colors.primary)
                    }
                    Hairline()
                }
            }
            if (view.denied) {
                val context = LocalContext.current
                Column {
                    Text("Microphone access is off. Allow it in Settings to transcribe your voice.")
                    FlushTextButton("Open settings", {
                        context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            Uri.fromParts("package", context.packageName, null)))
                    }, Modifier.testTag("mic_settings"))
                }
            } else {
                Quiet("Listen needs the microphone to turn your speech into text.")
            }
        }
        ListenPhase.Loading -> Quiet("Loading the model…", Modifier.testTag("loading"))
        ListenPhase.Finished -> if (state.settled.isBlank()) {
            Text("I heard nothing", Modifier.testTag("heard_nothing"), style = MaterialTheme.typography.titleLarge)
        }
        else -> Unit
    }
    if (state.settled.isNotEmpty() || state.interim.isNotEmpty()) {
        Text(buildAnnotatedString {
            append(state.settled)
            withStyle(SpanStyle(color = colors.onSurface.copy(alpha = 0.62f))) { append(state.interim) }
        }, Modifier.fillMaxWidth().testTag("transcript"), style = MaterialTheme.typography.titleLarge)
    }
}

@Composable
internal fun ListenControls(view: ShelfView, actions: Actions) {
    val state = view.listen
    val storage = view.storage.getValue(Task.Listen)
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (state.phase == ListenPhase.Finished) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (state.settled.isNotBlank()) {
                    var copied by remember(state.settled) { mutableStateOf(false) }
                    OutlinedButton({
                        context.getSystemService(ClipboardManager::class.java)
                            .setPrimaryClip(ClipData.newPlainText("Transcript", state.settled))
                        copied = true
                    }, Modifier.testTag("copy_transcript"), shape = ControlShape) {
                        Text(if (copied) "Copied" else "Copy")
                    }
                }
                TextButton(actions.clearTranscript, Modifier.testTag("clear_transcript")) { Text("Clear") }
            }
        }
        if (state.phase == ListenPhase.Listening || state.phase == ListenPhase.Finishing) {
            Quiet(when {
                state.phase == ListenPhase.Finishing -> "Finishing…"
                state.example -> "Transcribing the example…"
                else -> "Listening…"
            }, Modifier.testTag("listening"))
            Canvas(Modifier.fillMaxWidth().height(3.dp)) {
                drawLine(colors.outlineVariant, Offset(0f, center.y), Offset(size.width, center.y), size.height)
                val length = center.x * state.level
                drawLine(colors.primary, Offset(center.x - length, center.y), Offset(center.x + length, center.y),
                    size.height, cap = StrokeCap.Round)
            }
        }
        val button = Modifier.fillMaxWidth().heightIn(min = 60.dp)
        when {
            state.busy -> Button(actions.stopListening, button.testTag("listen_stop"),
                enabled = state.phase != ListenPhase.Finishing, shape = ControlShape) {
                Text("Stop", style = MaterialTheme.typography.titleMedium)
            }
            !storage.onPhone -> Button({ actions.show(SheetKind.Download, Task.Listen) },
                button.testTag("listen_download"), enabled = !storage.downloading && !storage.deleting, shape = ControlShape) {
                Text(storage.downloadLabel, style = MaterialTheme.typography.titleMedium)
            }
            !view.denied -> Button(actions.startListening, button.testTag("listen_start"),
                enabled = !storage.deleting, shape = ControlShape) {
                Text("Start", style = MaterialTheme.typography.titleMedium)
            }
        }
    }
}
