package io.github.johnrocky.modelshelf.snippets

import android.content.Context
import io.github.johnrocky.hfmodels.HfModels
import io.github.johnrocky.hfmodels.ModelRef
import io.github.johnrocky.hfmodels.mediapipe.SpeechChunk
import io.github.johnrocky.hfmodels.mediapipe.StreamingSpeak
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

// snippet:start
suspend fun speak(
    context: Context,
    ref: ModelRef,
    text: String,
    voice: String = "af_heart",
    onAudio: (SpeechChunk) -> Unit,
) {
    val models = HfModels(context)
    try {
        val model = models.fromPretrained(
            ref, StreamingSpeak,
        )
        model.synthesize(text, voice).collect {
            onAudio(it)
        }
    } finally {
        withContext(NonCancellable) {
            models.closeAndJoin()
        }
    }
}
// snippet:end
