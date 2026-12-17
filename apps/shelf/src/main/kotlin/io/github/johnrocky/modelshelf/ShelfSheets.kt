package io.github.johnrocky.modelshelf

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.johnrocky.hfmodels.HfModelsVersion
import kotlinx.coroutines.delay

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ShelfSheet(sheet: Sheet, offer: Offer, storage: Storage, actions: Actions) {
    val density = LocalDensity.current
    ModalBottomSheet(
        onDismissRequest = actions.dismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surface,
        sheetMaxWidth = ContentWidth,
        dragHandle = null,
    ) {
        CompositionLocalProvider(LocalDensity provides density) {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                val task = sheet.task
                when (sheet.kind) {
                    SheetKind.Download -> {
                        SheetTitle("Download ${task.modelName}")
                        Text("${size(offer.bytes)} download", style = MaterialTheme.typography.bodyLarge)
                        if (storage.canContinue) Quiet("${bytes(storage.bytes)} / ${bytes(storage.total)} so far")
                        Link(offer.licence, offer.licenceUrl)
                        Text("You can delete this model from Shelf at any time.",
                            style = MaterialTheme.typography.bodyLarge)
                        Quiet("On a metered connection, the download counts toward your data plan.")
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button({ actions.download(task) }, Modifier.testTag("confirm_download"), shape = ControlShape) { Text(storage.downloadLabel) }
                            TextButton(actions.dismiss) { Text("Not now") }
                        }
                    }
                    SheetKind.Delete -> {
                        SheetTitle("Delete ${task.modelName}?")
                        Text("This removes the model’s files from the phone. You can download it again from Shelf.")
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button({ actions.delete(task) }, Modifier.testTag("confirm_delete"), shape = ControlShape) { Text("Delete model") }
                            TextButton(actions.dismiss) { Text("Keep model") }
                        }
                    }
                    SheetKind.Code -> CodeSheet(offer, actions.dismiss)
                }
            }
        }
    }
}

@Composable
private fun SheetTitle(title: String) =
    Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineMedium)

@Composable
private fun CodeSheet(offer: Offer, close: () -> Unit) {
    val context = LocalContext.current
    val filename = "${offer.task.name}Snippet.kt"
    val kotlin = remember(context.assets, filename) {
        context.assets.open("snippets/$filename.txt").bufferedReader().use { it.readText() }
    }
    val repo = "https://github.com/john-rocky/hfmodels-android"
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text("Use in my app", Modifier.weight(1f).semantics { heading() },
            style = MaterialTheme.typography.headlineMedium)
        TextButton(close) { Text("Close") }
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Link("Setup guide", "$repo/blob/main/docs/getting-started.md")
        Link("Source of this screen",
            "$repo/blob/main/apps/shelf/src/main/kotlin/io/github/johnrocky/modelshelf/${offer.task.name}Screen.kt")
    }
    val sdk = HfModelsVersion.SDK_VERSION
    val version = sdk.removeSuffix("-SNAPSHOT")
    Column {
        val module = if (offer.task == Task.Listen || offer.task == Task.Speak) "mediapipe" else "litertlm"
        val dependency = "io.github.john-rocky.hfmodels:hfmodels-$module:$version"
        CodeBlock("Gradle", "implementation(\"$dependency\")",
            "implementation(\n    \"$dependency\"\n)")
        if (sdk.endsWith("-SNAPSHOT")) Quiet("This version is not on Maven Central yet.", Modifier.padding(top = 6.dp))
    }
    val model = "ModelRef(\n    \"${offer.ref.repoId}\",\n    revision = \"${offer.ref.revision}\",\n" +
        "    variant = \"${offer.ref.variant}\",\n)"
    CodeBlock("Model", model)
    Quiet("Pass this ModelRef as ref. Copy includes the Kotlin imports.")
    if (offer.task == Task.Listen) Quiet("Supply 16 kHz mono audio as floats from −1 to 1. End the flow to finish.")
    if (offer.task == Task.Speak) Quiet("Each chunk has mono samples, the sample rate and any word times.")
    CodeBlock("Kotlin", kotlin, kotlin.substringAfter("\n\n", kotlin))
}

@Composable
private fun CodeBlock(label: String, code: String, preview: String = code) {
    val context = LocalContext.current
    var copies by remember(code) { mutableIntStateOf(0) }
    var copied by remember(code) { mutableStateOf(false) }
    LaunchedEffect(copies) {
        if (copies > 0) {
            delay(2_000)
            copied = false
        }
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(label, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            TextButton(onClick = {
                context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(label, code))
                copied = true
                copies++
            }, modifier = Modifier.testTag("copy_${label.lowercase()}")
                .semantics { liveRegion = LiveRegionMode.Polite }) { Text(if (copied) "Copied" else "Copy") }
        }
        Box(Modifier.fillMaxWidth().heightIn(max = 330.dp).clip(ControlShape)
            .background(MaterialTheme.colorScheme.surfaceVariant).verticalScroll(rememberScrollState())) {
            SelectionContainer {
                Text(preview.trimEnd(), Modifier.horizontalScroll(rememberScrollState()).padding(8.dp),
                    softWrap = false,
                    style = MaterialTheme.typography.bodySmall.copy(
                        fontFamily = FontFamily.Monospace, fontSize = 8.sp, lineHeight = 12.sp,
                    ))
            }
        }
    }
}
