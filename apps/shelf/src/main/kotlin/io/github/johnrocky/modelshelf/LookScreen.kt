package io.github.johnrocky.modelshelf

import android.content.res.Configuration
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.google.ai.edge.litertlm.Content
import com.google.ai.edge.litertlm.Contents
import io.github.johnrocky.hfmodels.litertlm.ChatSession
import io.github.johnrocky.hfmodels.litertlm.text

suspend fun streamLook(
    session: ChatSession,
    question: String,
    firstPhotoJpeg: ByteArray?,
    onChunk: (reasoning: String, answer: String) -> Unit,
) {
    val contents = if (firstPhotoJpeg == null) Contents.of(question)
        else Contents.of(Content.ImageBytes(firstPhotoJpeg), Content.Text(question))
    session.stream(contents).collect { onChunk("", it.text) }
}

@Composable
fun LookScreen(conversation: Conversation, storage: Storage, actions: Actions) {
    TaskHeading(Task.Look)
    val photo = conversation.photo
    if (photo != null) {
        val landscapePreview = conversation.turns.isEmpty() &&
            LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
        val width = if (landscapePreview) Modifier.widthIn(max = 175.dp) else Modifier
        val bitmap = remember(photo) { photo.bitmap.asImageBitmap() }
        Column {
            Image(
                bitmap, photo.label,
                width.fillMaxWidth().aspectRatio(photo.bitmap.width.toFloat() / photo.bitmap.height)
                    .clip(CardShape).testTag("selected_photo"),
                contentScale = ContentScale.Fit,
            )
            if (!conversation.busy) {
                FlushTextButton("Change photo", actions.chooseExamples, Modifier.testTag("change_photo"))
            }
        }
    } else {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            for (example in photoExamples) {
                Column(
                    Modifier.width(92.dp).clip(ControlShape).clickable(role = Role.Button, onClickLabel = "Use ${example.label}") {
                        actions.example(example)
                    }.testTag("example_${example.file.substringBefore('.')}"),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    ExamplePhoto(example, Modifier.fillMaxWidth().aspectRatio(1.33f).clip(ControlShape))
                    Text(example.label, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(actions.pick, shape = ControlShape) { Text("Pick photo") }
            OutlinedButton(actions.take, shape = ControlShape) { Text("Take photo") }
        }
    }
    Hairline()
    ConversationBody(Task.Look, conversation, storage, actions)
}
