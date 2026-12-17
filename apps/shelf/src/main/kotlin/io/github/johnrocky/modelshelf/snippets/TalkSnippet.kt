package io.github.johnrocky.modelshelf.snippets

import android.content.Context
import com.google.ai.edge.litertlm.Contents
import io.github.johnrocky.hfmodels.BackendKind.CPU
import io.github.johnrocky.hfmodels.BackendPolicy
import io.github.johnrocky.hfmodels.BackendPolicy.Require
import io.github.johnrocky.hfmodels.HfModels
import io.github.johnrocky.hfmodels.LoadOptions
import io.github.johnrocky.hfmodels.ModelRef
import io.github.johnrocky.hfmodels.Tasks
import io.github.johnrocky.hfmodels.litertlm.GenerationOptions
import io.github.johnrocky.hfmodels.litertlm.text
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

// snippet:start
suspend fun talk(
    context: Context,
    ref: ModelRef,
    question: String,
    backend: BackendPolicy = Require(CPU),
    onText: (String) -> Unit,
) {
    val models = HfModels(context)
    try {
        val model = models.fromPretrained(
            ref, Tasks.Chat,
            LoadOptions(backendPolicy = backend),
        )
        val session = model.createConversation()
        val opts = GenerationOptions(enableThinking = false)
        session.stream(Contents.of(question), opts)
            .collect { onText(it.text) }
    } finally {
        withContext(NonCancellable) {
            models.closeAndJoin()
        }
    }
}
// snippet:end
