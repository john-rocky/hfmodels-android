package io.github.johnrocky.modelshelf

import android.content.Context
import io.github.johnrocky.hfmodels.BackendKind
import io.github.johnrocky.hfmodels.BackendPolicy
import io.github.johnrocky.hfmodels.ErrorCode
import io.github.johnrocky.hfmodels.HfModels
import io.github.johnrocky.hfmodels.HfModelsOptions
import io.github.johnrocky.hfmodels.InputKind
import io.github.johnrocky.hfmodels.LoadEvent
import io.github.johnrocky.hfmodels.LoadOptions
import io.github.johnrocky.hfmodels.ModelException
import io.github.johnrocky.hfmodels.ModelPlan
import io.github.johnrocky.hfmodels.NetworkPolicy
import io.github.johnrocky.hfmodels.Tasks
import io.github.johnrocky.hfmodels.catalog.Catalog
import io.github.johnrocky.hfmodels.PreparedModel
import io.github.johnrocky.hfmodels.mediapipe.LiveTranscribe
import io.github.johnrocky.hfmodels.mediapipe.StreamingSpeak
import io.github.johnrocky.hfmodels.store.ArtifactRef
import io.github.johnrocky.hfmodels.store.ModelStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The only SDK client. Downloads and model preparation are separate so navigation leaves transfers alone. */
class ShelfModels(
    context: Context,
    catalog: Catalog,
    private val offers: Map<Task, Offer>,
    private val backends: Map<Task, BackendPolicy>,
) {
    private val models = HfModels(context, HfModelsOptions(catalog = catalog))
    private val store = ModelStore(models.root)

    val holder = ModelHolder { task ->
        val plan = cachedPlan(task)
        models.prepare(models.download(plan))
    }

    suspend fun localStorage(task: Task): Storage {
        val plan = cachedPlan(task)
        if (plan.bytesToDownload == 0L) return Storage(onPhone = true)
        val present = withContext(Dispatchers.IO) {
            plan.files.sumOf { file ->
                val artifact = ArtifactRef(file.path.substringAfterLast('/'), file.url, file.sha256, file.bytes)
                store.bytesPresent(artifact).coerceIn(0L, file.bytes)
            }
        }
        return Storage(bytes = present, total = plan.totalBytes)
    }

    suspend fun download(task: Task, progress: (LoadEvent) -> Unit) {
        val offer = offers.getValue(task)
        val plan = planFor(task, NetworkPolicy.Any)
        check(plan.files.map { it.sha256 }.toSet() == offer.hashes) {
            "The pinned model files differ from the files offered for download."
        }
        models.download(plan, progress)
    }

    suspend fun delete(task: Task) {
        holder.closeFor(task)
        val plan = cachedPlan(task)
        withContext(Dispatchers.IO) { models.evict(plan) }
    }

    suspend fun storageBytes(): Long = withContext(Dispatchers.IO) { models.cacheBytes() }

    private suspend fun cachedPlan(task: Task) = planFor(task, NetworkPolicy.Offline)

    private suspend fun planFor(task: Task, network: NetworkPolicy): ModelPlan<out PreparedModel> {
        // The pinned commit is in the bundled catalog, so this works offline.
        val operation = when (task) {
            Task.Listen -> LiveTranscribe
            Task.Speak -> StreamingSpeak
            Task.Talk, Task.Look -> Tasks.Chat
        }
        return models.inspect(offers.getValue(task).ref, operation, options(task, network))
    }

    private fun options(task: Task, network: NetworkPolicy) =
        LoadOptions(
            networkPolicy = network,
            // On the GPU, LFM3 int8 left an 8 GB Pixel 8a low on free memory and MiniCPM-V did not load twice on a Pixel 11 Pro.
            backendPolicy = backends[task] ?: BackendPolicy.Require(BackendKind.CPU),
            requiredInputs = when (task) {
                Task.Look -> setOf(InputKind.TEXT, InputKind.IMAGE)
                Task.Listen -> setOf(InputKind.AUDIO)
                Task.Talk, Task.Speak -> setOf(InputKind.TEXT)
            },
        )
}

data class Problem(val sentence: String, val code: String? = null)

fun problemOf(error: Exception, downloading: Boolean = false): Problem {
    val code = (error as? ModelException)?.code
    val text = when (code) {
        ErrorCode.OFFLINE_CACHE_MISS -> "This model is missing from the phone. Connect to the internet and download it from Shelf."
        ErrorCode.STORAGE_FULL -> "There isn’t enough space for this model. Free some storage, then try the download again."
        ErrorCode.NETWORK_ERROR -> "The download couldn’t connect or was interrupted. Connect to the internet and try again to resume."
        ErrorCode.RUNTIME_VERSION_MISMATCH -> "This version of Model Shelf can’t run this model. Update the app, then try again."
        ErrorCode.CHECKSUM_MISMATCH -> "The download failed its file check. Try downloading it again."
        ErrorCode.INVALID_INPUT -> "The model couldn’t read this input. Try another photo or a shorter question."
        ErrorCode.CONTEXT_LIMIT_EXCEEDED -> "This conversation is too long for the model. Start a new chat or choose the photo again."
        ErrorCode.INFERENCE_FAILED, ErrorCode.SESSION_INVALIDATED -> "The model couldn’t finish this answer. Try sending your question again."
        ErrorCode.NATIVE_STOP_TIMEOUT -> "The model took too long to stop. Close and reopen Model Shelf before trying again."
        else -> if (downloading) "The download stopped before the model was complete. It can start again once the phone is online."
            else "The phone couldn’t load or run this model. Close other apps to free memory, then try again."
    }
    return Problem(text, code?.name)
}
