package io.github.johnrocky.hfmodels.samples.unlimitedocr

import android.os.SystemClock
import android.util.Log
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.BenchmarkInfo
import com.google.ai.edge.litertlm.Content
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.ExperimentalApi
import com.google.ai.edge.litertlm.ExperimentalFlags
import com.google.ai.edge.litertlm.Message
import com.google.ai.edge.litertlm.MessageCallback
import com.google.ai.edge.litertlm.NoRepeatNgramConfig
import java.io.File
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors

internal object ModelHost {
  private const val TAG = "UnlimitedOCR"
  private const val DECODER_THREADS = 4

  // Reads and releases share one worker across activity instances.
  val worker = Executors.newSingleThreadExecutor()
  private var loaded: LoadedEngine? = null

  private data class LoadedEngine(
    val owner: Any,
    val model: OcrModel,
    val file: VerifiedModelFile,
    val engine: Engine,
  )

  data class ReadResult(val text: String, val timing: String)

  private data class Recognition(
    val text: String,
    val finishedAt: Long,
    val firstTextNanos: Long?,
    val benchmark: BenchmarkInfo?,
  )

  @OptIn(ExperimentalApi::class)
  fun read(
    owner: Any,
    filesDir: File,
    model: OcrModel,
    png: ByteArray,
    tappedAt: Long,
    onVerified: () -> Unit,
    onChunk: (String, List<LayoutBox>) -> Unit,
  ): ReadResult {
    val directory = File(filesDir, "unlimited-ocr")
    val modelFile = File(directory, model.fileName)
    val verified = try {
      ModelFileVerifier.verify(modelFile, model.bytes, model.sha256)
    } catch (failure: Exception) {
      if (loaded?.model == model) closeAfterFailure(failure)
      throw failure
    }
    onVerified()

    val current = loaded
    val engine: Engine
    val engineStartedAt: Long?
    val engineStartNanos: Long?
    if (current != null && current.owner === owner && current.file == verified) {
      engine = current.engine
      engineStartedAt = null
      engineStartNanos = null
    } else {
      closeEngine()
      val cache = File(directory, "cache/${model.revision}")
      check(cache.isDirectory || cache.mkdirs()) { "Could not create the model cache directory." }

      ExperimentalFlags.enableBenchmark = true
      engineStartedAt = SystemClock.elapsedRealtimeNanos()
      engine = Engine(
        EngineConfig(
          modelPath = modelFile.absolutePath,
          backend = Backend.CPU(threadCount = DECODER_THREADS),
          visionBackend = Backend.CPU(),
          maxNumImages = 1,
          cacheDir = cache.absolutePath,
        ),
      )
      engine.initialize()
      engineStartNanos = SystemClock.elapsedRealtimeNanos() - engineStartedAt
      loaded = LoadedEngine(owner, model, verified, engine)
    }

    val (text, finishedAt, firstTextNanos, benchmark) = try {
      recognize(engine, model, png, onChunk)
    } catch (failure: Exception) {
      closeAfterFailure(failure)
      throw failure
    }
    val totalNanos = finishedAt - tappedAt
    val readTime = String.format(Locale.US, "Read in %.1f s", totalNanos / 1e9)
    val timing = if (engineStartNanos == null) readTime else {
      readTime + String.format(Locale.US, " (engine start %.1f s)", engineStartNanos / 1e9)
    }
    val engineStart = engineStartNanos?.let { seconds(it / 1e9) } ?: "0.000 s (reused)"
    val engineToEnd = engineStartedAt?.let { seconds((finishedAt - it) / 1e9) } ?: "n/a (reused)"
    val firstToken = benchmark?.timeToFirstTokenInSecond?.takeIf { it.isFinite() && it > 0 }
    val first = when {
      firstToken != null -> "first_token=${seconds(firstToken)}"
      firstTextNanos != null -> "first_token=n/a | first_text=${seconds(firstTextNanos / 1e9)}"
      else -> "first_token=n/a"
    }
    val tokens = benchmark?.lastDecodeTokenCount ?: 0
    val rate = benchmark?.lastDecodeTokensPerSecond ?: 0.0
    val decode = when {
      tokens > 0 && rate.isFinite() && rate > 0 -> String.format(Locale.US, "decode=%.1f tok/s (%d tokens)", rate, tokens)
      tokens > 0 -> "decode=n/a ($tokens tokens)"
      else -> "output_chars=${text.codePointCount(0, text.length)}"
    }
    Log.i(
      TAG,
      "${model.displayName}: $timing | decoder_cpu_threads=$DECODER_THREADS | engine_start=$engineStart" +
        " | $first | $decode | engine_to_last_text=$engineToEnd | total=${seconds(totalNanos / 1e9)}",
    )
    return ReadResult(text, timing)
  }

  private fun seconds(value: Double) = String.format(Locale.US, "%.3f s", value)

  @OptIn(ExperimentalApi::class)
  private fun recognize(
    engine: Engine,
    model: OcrModel,
    png: ByteArray,
    onChunk: (String, List<LayoutBox>) -> Unit,
  ): Recognition {
    return engine.createConversation(ConversationConfig()).use { conversation ->
      val done = CountDownLatch(1)
      val reply = StreamingReply()
      var failure: Throwable? = null
      var firstTextAt: Long? = null
      var lastTextAt: Long? = null
      var completedAt = 0L

      // Each file's template adds its own prompt to this image-only message.
      val contents = Contents.of(Content.ImageBytes(png))
      val sentAt = SystemClock.elapsedRealtimeNanos()
      conversation.sendMessageAsync(
        contents,
        object : MessageCallback {
          override fun onMessage(message: Message) {
            val receivedAt = SystemClock.elapsedRealtimeNanos()
            for (content in message.contents.contents) {
              if (content is Content.Text) {
                if (content.text.isNotEmpty()) {
                  if (firstTextAt == null) firstTextAt = receivedAt
                  lastTextAt = receivedAt
                  onChunk(content.text, reply.append(content.text))
                }
              }
            }
          }

          override fun onDone() {
            completedAt = SystemClock.elapsedRealtimeNanos()
            done.countDown()
          }

          override fun onError(throwable: Throwable) {
            failure = throwable
            done.countDown()
          }
        },
        noRepeatNgramConfig = NoRepeatNgramConfig(noRepeatNgramSize = 35, windowSize = 128),
        maxOutputToken = model.maxOutputTokens,
      )
      done.await()
      failure?.let { throw IllegalStateException(it.message ?: "OCR inference failed.", it) }
      val benchmark = try {
        conversation.getBenchmarkInfo()
      } catch (failure: Exception) {
        Log.w(TAG, "Could not read the decoder benchmark for ${model.displayName}.", failure)
        null
      }
      Recognition(reply.text, lastTextAt ?: completedAt, firstTextAt?.minus(sentAt), benchmark)
    }
  }

  fun release(owner: Any) {
    worker.execute {
      if (loaded?.owner === owner) {
        runCatching { closeEngine() }.onFailure { Log.e(TAG, "Could not close the OCR engine.", it) }
      }
    }
  }

  private fun closeAfterFailure(failure: Exception) {
    runCatching { closeEngine() }.onFailure { failure.addSuppressed(it) }
  }

  private fun closeEngine() {
    loaded?.engine?.close()
    loaded = null
  }
}
