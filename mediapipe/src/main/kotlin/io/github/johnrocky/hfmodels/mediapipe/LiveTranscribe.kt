package io.github.johnrocky.hfmodels.mediapipe

import com.google.mediapipe.tasks.audio.audiotranscriber.AudioTranscriber
import com.google.mediapipe.tasks.audio.audiotranscriber.AudioTranscriberResult
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.core.Delegate
import io.github.johnrocky.hfmodels.*
import io.github.johnrocky.hfmodels.speech.LiveTranscriber

/** MediaPipe streaming and whole-clip speech recognition. */
object LiveTranscribe : Task<LiveTranscriber> {
    override val id = "transcribe"
    override val handler: Handler<LiveTranscriber> = MediaPipeHandler
}

internal object MediaPipeHandler : Handler<LiveTranscriber> {
    override val id = "mediapipe.transcribe"
    override val abi = 1
    override val runtime = "mediapipe"
    override val runtimeVersion: String = BuildConfig.MEDIAPIPE_VERSION

    override fun prepare(
        local: LocalModel<LiveTranscriber>, host: PrepareHost, onProgress: (LoadEvent) -> Unit,
    ): LiveTranscriber {
        val plan = local.plan
        val context = host.appContext ?: throw ModelException(ErrorCode.UNSUPPORTED_CONFIGURATION, "Android context required")
        val file = local.files["main"] ?: throw ModelException(ErrorCode.MANIFEST_INVALID, "Missing main model in profile")
        val backend = plan.profile.components["inference"]
            ?: throw ModelException(ErrorCode.MANIFEST_INVALID, "Missing inference component")
        if (backend == BackendKind.NPU) throw ModelException(ErrorCode.UNSUPPORTED_CONFIGURATION, "Select CPU or GPU")
        onProgress(LoadEvent.Initializing(plan.profile.id))
        val info = PreparedModelInfo(
            repoId = plan.ref.repoId, commit = plan.modelOrigin.commit, descriptorSha256 = plan.descriptorSha256,
            descriptorOrigin = plan.descriptorOrigin, bindingSource = plan.bindingSource, variantId = plan.variant.id,
            profileId = plan.profile.id, sdkVersion = host.sdkVersion, handlerId = id, handlerAbi = abi,
            runtime = runtime, runtimeVersion = runtimeVersion, declaredInputs = plan.variant.inputs,
            enabledInputs = plan.enabledInputs, requestedBackendPolicy = plan.options.backendPolicy,
            components = mapOf("inference" to ComponentReport(backend, backend)), excludedProfiles = plan.excludedProfiles,
            fallbackHistory = emptyList(), verification = plan.verification, notes = emptyList(),
            files = local.files.mapValues { it.value.absolutePath },
        )
        return StreamingModel(info, host::onModelClosed) {
            if (!file.isFile) throw ModelException(ErrorCode.OFFLINE_CACHE_MISS, "Model file is missing")
            val base = BaseOptions.builder().setModelAssetPath(file.absolutePath)
                .setDelegate(if (backend == BackendKind.CPU) Delegate.CPU else Delegate.GPU).build()
            val options = AudioTranscriber.AudioTranscriberOptions.builder()
                .setBaseOptions(base).setSampleRateHz(16000).setEnableInterimResults(true)
                .setCacheDir(host.cacheDir.absolutePath).build()
            MediaPipeEngine(AudioTranscriber.createFromOptions(context, options))
        }
    }
}

private class MediaPipeEngine(private val task: AudioTranscriber) : Engine {
    override fun transcribe(samples: FloatArray, end: Boolean) = task.transcribe(samples, end).pieces()
    override fun finish() = task.finishStream().pieces()
    override fun close() = task.close()

    private fun AudioTranscriberResult.pieces() = segments().map {
        Piece(it.transcript(), it.isFinal(), it.fromTimestampMs(), it.toTimestampMs())
    }
}
