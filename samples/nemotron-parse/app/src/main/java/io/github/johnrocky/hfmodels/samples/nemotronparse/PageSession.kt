package io.github.johnrocky.hfmodels.samples.nemotronparse

import android.app.Application
import android.graphics.Bitmap
import android.os.SystemClock
import android.util.AtomicFile
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.MutableLiveData
import java.io.File
import java.util.concurrent.Executors
import org.json.JSONArray
import org.json.JSONObject

data class PageResult(val photo: Bitmap, val blocks: List<Block>, val name: String)
data class ScreenState(val message: String, val busy: Boolean = false, val start: Long = 0,
                       val tokens: Int = 0, val result: PageResult? = null, val finished: Long = SystemClock.elapsedRealtime())

private val STAGES = mapOf(
  "Loading E2" to "Loading the image encoder", "E2" to "Looking at the page",
  "Loading X" to "Loading the decoder", "X" to "Preparing the decoder",
  "Loading D" to "Loading the decoder", "D" to "Writing the page's blocks",
)

class PageSession(private val app: Application) : AndroidViewModel(app) {
  private val worker = Executors.newSingleThreadExecutor()
  val models = File(app.filesDir, "models")
  val state = MutableLiveData(ScreenState("Choose a page to parse."))
  private var lastResult: PageResult? = null

  fun download() = submit { start ->
    ModelFiles.prepare(models, true) { update(it, start) }
    ScreenState("Model ready.", result = lastResult)
  }

  fun parse(input: PageInput) = submit { start ->
    val stem = input.name.substringBeforeLast('.').replace(Regex("[^a-zA-Z0-9_-]"), "_")
    val file = File(File(app.filesDir, "runs").apply { mkdirs() }, "$stem.json")
    try {
      lastResult = null
      val before = SystemClock.elapsedRealtime()
      ModelFiles.prepare(models, false) { update(it, start) }
      update("Reading photo", start)
      val (bitmap, page) = input.read(app)
      lastResult = PageResult(bitmap, emptyList(), input.name)
      val tokenizer = PageTokenizer(File(models, "scripts/tokenizer.json"))
      val geometry = PageGeometry(page.width, page.height)
      // Each block is shown as soon as the model has closed it: its corners, its text and its class.
      var shown = 0
      val runtime = ParseRuntime(app, { stage, tokens -> update(STAGES[stage] ?: stage, start, tokens) }) { ids ->
        val blocks = Layout.blocks(tokenizer.decode(ids), geometry)
        if (blocks.size > shown) {
          shown = blocks.size
          lastResult = PageResult(bitmap, blocks, input.name)
          update(STAGES.getValue("D"), start, ids.size - 6)
        }
      }
      val inference = runtime.parse(page)
      val generated = inference.ids.size - 6
      update("Decoding text", start, generated)
      val text = tokenizer.decode(inference.ids)
      val blocks = Layout.blocks(text, geometry)
      val ordered = JSONArray()
      blocks.forEach { b -> ordered.put(JSONObject().put("label", b.label).put("box", JSONArray(b.box)).put("text", b.text)) }
      val peak = File("/proc/self/status").useLines { lines ->
        lines.first { it.startsWith("VmHWM:") }.substringAfter(':').trim().substringBefore(' ').toLong() * 1024
      }
      val report = JSONObject().put("page", input.name).put("backend", "CPU").put("threads", 8)
        .put("width", page.width).put("height", page.height).put("ids", JSONArray(inference.ids))
        .put("text", text).put("blocks", ordered).put("stage_ms", JSONObject(inference.timesMs))
        .put("elapsed_ms", SystemClock.elapsedRealtime() - before).put("peak_rss_bytes", peak)
      write(file, report)
      lastResult = PageResult(bitmap, blocks, input.name)
      ScreenState("Parsed ${blocks.size} blocks", tokens = generated, start = start, result = lastResult)
    } catch (e: Exception) {
      write(file, JSONObject().put("page", input.name).put("error", e.toString()))
      throw e
    }
  }

  private fun write(file: File, json: JSONObject) {
    val atomic = AtomicFile(file)
    val out = atomic.startWrite()
    try {
      out.write(json.toString(2).toByteArray(Charsets.UTF_8))
      atomic.finishWrite(out)
    } catch (e: Throwable) { atomic.failWrite(out); throw e }
  }

  private fun update(message: String, start: Long, tokens: Int = 0) {
    if (Thread.currentThread().isInterrupted) throw InterruptedException()
    state.postValue(ScreenState(message, true, start, tokens, lastResult))
  }

  private fun submit(job: (Long) -> ScreenState) {
    if (state.value?.busy == true) return
    val start = SystemClock.elapsedRealtime()
    state.value = ScreenState("Preparing", true, start, result = lastResult)
    worker.execute {
      try { state.postValue(job(start)) }
      catch (e: Exception) { state.postValue(ScreenState(e.message ?: e.toString(), result = lastResult)) }
      catch (e: OutOfMemoryError) { state.postValue(ScreenState("Insufficient memory to parse this photo.")) }
    }
  }

  override fun onCleared() { worker.shutdownNow() }
}
