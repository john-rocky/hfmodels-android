package io.github.johnrocky.modelshelf.snippets

import android.content.Context
import com.google.ai.edge.litertlm.Content
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.SamplerConfig
import io.github.johnrocky.hfmodels.BackendKind.CPU
import io.github.johnrocky.hfmodels.BackendPolicy
import io.github.johnrocky.hfmodels.BackendPolicy.Require
import io.github.johnrocky.hfmodels.HfModels
import io.github.johnrocky.hfmodels.InputKind.IMAGE
import io.github.johnrocky.hfmodels.InputKind.TEXT
import io.github.johnrocky.hfmodels.LoadOptions
import io.github.johnrocky.hfmodels.ModelRef
import io.github.johnrocky.hfmodels.Tasks.Chat
import io.github.johnrocky.hfmodels.litertlm.text
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

// snippet:start
suspend fun look(
    context: Context, ref: ModelRef, photo: ByteArray,
    question: String,
    backend: BackendPolicy = Require(CPU),
    onText: (String) -> Unit,
) {
    val models = HfModels(context)
    try {
        val opts = LoadOptions(backendPolicy = backend,
            requiredInputs = setOf(TEXT, IMAGE))
        val model = models.fromPretrained(ref, Chat, opts)
        val config = ConversationConfig(
            samplerConfig = SamplerConfig(1, 0.95, 1.0),
        )
        val image = Content.ImageBytes(photo)
        model.createConversation(config).stream(
            Contents.of(image, Content.Text(question)))
            .collect { onText(it.text) }
    } finally {
        withContext(NonCancellable) {
            models.closeAndJoin()
        }
    }
}
// snippet:end
