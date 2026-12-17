package io.github.johnrocky.modelshelf

import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri

@Composable
fun ShelfScreen(offers: Map<Task, Offer>, states: Map<Task, Storage>, used: Long, actions: Actions) {
    Text("Shelf", style = MaterialTheme.typography.displaySmall)
    for (task in Task.entries) {
        val offer = offers.getValue(task)
        val state = states.getValue(task)
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(task.modelName, style = MaterialTheme.typography.headlineMedium)
            Text(task.purpose, style = MaterialTheme.typography.bodyLarge)
            Text("${size(offer.bytes)} download", style = MaterialTheme.typography.bodyMedium)
            Link(offer.licence, offer.licenceUrl)
            Quiet(if (offer.phones.isEmpty()) "Not checked on a phone yet" else "Passed on ${offer.phones.joinToString()}")
            StorageStatus(state, task, actions)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!state.downloading && !state.deleting) {
                    if (state.onPhone) {
                        OutlinedButton({ actions.show(SheetKind.Delete, task) }, Modifier.testTag("delete_${task.name.lowercase()}"), shape = ControlShape) { Text("Delete") }
                    } else {
                        OutlinedButton({ actions.show(SheetKind.Download, task) }, shape = ControlShape) {
                            Text(state.downloadLabel)
                        }
                    }
                }
                TextButton({ actions.navigate(Page.valueOf(task.title)) }, Modifier.testTag("open_${task.name.lowercase()}")) {
                    Text("Open ${task.title}")
                }
            }
        }
        Hairline()
    }
    Text("Model storage · ${size(used)}", style = MaterialTheme.typography.bodyMedium)
}

@Composable
fun StorageStatus(state: Storage, task: Task, actions: Actions, showIdle: Boolean = true) {
    when {
        state.downloading -> Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (state.total > 0) {
                LinearProgressIndicator(
                    progress = { (state.bytes.toFloat() / state.total).coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth(),
                    trackColor = MaterialTheme.colorScheme.primaryContainer,
                )
            } else {
                LinearProgressIndicator(Modifier.fillMaxWidth(), trackColor = MaterialTheme.colorScheme.primaryContainer)
            }
            val detail = if (state.total > 0) " · ${bytes(state.bytes)} / ${bytes(state.total)}" else ""
            Quiet((if (state.verifying) "Checking download" else "Downloading") + detail)
            FlushTextButton("Cancel download", { actions.cancelDownload(task) }, Modifier.testTag("cancel_download"))
        }
        state.deleting -> Quiet("Deleting model…")
        showIdle -> Quiet(when {
            state.onPhone -> "On the phone"
            state.canContinue -> "${bytes(state.bytes)} / ${bytes(state.total)} so far"
            else -> "Not downloaded"
        })
    }
    state.problem?.let { ProblemText(it) }
}

@Composable
fun Link(label: String, url: String) {
    val context = LocalContext.current
    FlushTextButton(label, {
        try {
            context.startActivity(Intent(Intent.ACTION_VIEW, url.toUri()))
        } catch (_: android.content.ActivityNotFoundException) {
            android.widget.Toast.makeText(context, "Install a browser to open this link.", android.widget.Toast.LENGTH_LONG).show()
        }
    })
}

@Composable
fun Hairline() = HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

@Composable
fun Quiet(value: String, modifier: Modifier = Modifier) =
    Text(value, modifier, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
fun size(value: Long): String {
    val locale = LocalConfiguration.current.locales[0]
    return when {
        value >= 1_000_000_000 -> String.format(locale, "%.2f GB", value / 1e9)
        value >= 1_000_000 -> String.format(locale, "%.1f MB", value / 1e6)
        else -> bytes(value)
    }
}

@Composable
fun bytes(value: Long) = String.format(LocalConfiguration.current.locales[0], "%,d bytes", value)


val Storage.downloadLabel: String get() = when {
    canContinue -> "Continue download"
    problem != null -> "Retry download"
    else -> "Download"
}
