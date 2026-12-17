package io.github.johnrocky.modelshelf.snippets

import android.content.Context
import io.github.johnrocky.hfmodels.BackendKind.CPU
import io.github.johnrocky.hfmodels.BackendPolicy
import io.github.johnrocky.hfmodels.BackendPolicy.Require
import io.github.johnrocky.hfmodels.HfModels
import io.github.johnrocky.hfmodels.LoadOptions
import io.github.johnrocky.hfmodels.ModelRef
import io.github.johnrocky.hfmodels.mediapipe.LiveTranscribe
import io.github.johnrocky.hfmodels.speech.LiveTranscript
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext

// snippet:start
suspend fun listen(
    context: Context,
    ref: ModelRef = ModelRef(
        "mlboydaisuke/parakeet-tdt-0.6b-v3-8s-LiteRT",
    ),
    audio: Flow<FloatArray>,
    backend: BackendPolicy = Require(CPU),
    show: (LiveTranscript) -> Unit,
) {
    val models = HfModels(context)
    try {
        val model = models.fromPretrained(
            ref, LiveTranscribe,
            LoadOptions(backendPolicy = backend),
        )
        model.transcribe(audio).collect { show(it) }
    } finally {
        withContext(NonCancellable) {
            models.closeAndJoin()
        }
    }
}
// snippet:end
