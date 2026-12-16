package io.github.johnrocky.hfmodels.samples.nemotronparse

import android.content.Context
import android.os.SystemClock
import com.google.ai.edge.litert.Accelerator
import com.google.ai.edge.litert.CompiledModel
import com.google.ai.edge.litert.Environment
import com.google.ai.edge.litert.TensorBuffer
import java.io.File
import java.io.RandomAccessFile

data class Inference(val ids: List<Int>, val timesMs: Map<String, Long>)

private const val SIGNATURE = "serving_default"

class ParseRuntime(
  private val context: Context,
  private val progress: (String, Int) -> Unit,
  /** The prompt and every token so far, after each new token. */
  private val written: (List<Int>) -> Unit = {},
) {
  private val times = linkedMapOf<String, Long>()

  fun parse(page: RgbPage): Inference {
    val packDir = File(context.cacheDir, "parse-2.3.0-85765554").apply { mkdirs() }
    RandomAccessFile(File(packDir, "host.lock"), "rw").use { lock ->
      lock.channel.lock().use {
        Environment.create(context).use { env ->
          // TensorBuffers belong to this shared environment and survive closing a stage's model.
          // Pass the encoder and cross-attention activations directly between CPU graphs.
          val handoffs = mutableListOf<TensorBuffer>()
          try {
            fun project(stage: String, previous: TensorBuffer?): TensorBuffer =
              stage(stage, env, packDir) { model ->
                val output = model.createOutputBuffer("output_0", SIGNATURE)
                handoffs.add(output)
                fun invoke(input: TensorBuffer) =
                  model.run(mapOf("args_0" to input), mapOf("output_0" to output), SIGNATURE)
                if (previous == null) {
                  model.createInputBuffer("args_0", SIGNATURE).use { input ->
                    input.writeFloat(page.tensor())
                    invoke(input)
                  }
                } else {
                  invoke(previous)
                  handoffs.remove(previous)
                  previous.close()
                }
                output
              }
            val memory = project("E2", null)
            val cross = project("X", memory)
            val ids = stage("D", env, packDir) { model -> decode(model, cross) }
            return Inference(ids, times.toMap())
          } finally { handoffs.forEach { it.close() } }
        }
      }
    }
  }

  private fun <T> stage(name: String, env: Environment, dir: File, compute: (CompiledModel) -> T): T {
    progress("Loading $name", 0)
    val pack = File(dir, "$name.pack")
    val building = File(dir, "$name.building")
    val reuse = pack.length() > 0
    if (!reuse && building.exists()) check(building.delete()) { "Cannot reset partial $name cache" }
    val options = CompiledModel.Options(Accelerator.CPU).apply {
      cpuOptions = CompiledModel.CpuOptions(numThreads = 8,
        xnnPackWeightCachePath = (if (reuse) pack else building).absolutePath)
    }
    val start = SystemClock.elapsedRealtime()
    val path = File(context.filesDir, "models/graphs/$name.tflite")
    val result = CompiledModel.create(path.absolutePath, options, env).use { model ->
      val ready = SystemClock.elapsedRealtime()
      times["${name}_load"] = ready - start
      progress(name, 0)
      compute(model).also { times["${name}_run"] = SystemClock.elapsedRealtime() - ready }
    }
    if (!reuse) check(building.length() > 0 && building.renameTo(pack)) { "Missing $name packed weights" }
    return result
  }

  private fun decode(model: CompiledModel, cross: TensorBuffer): List<Int> {
    val owned = mutableListOf<TensorBuffer>()
    fun input(name: String) = model.createInputBuffer(name, SIGNATURE).also { owned.add(it) }
    fun output(name: String) = model.createOutputBuffer(name, SIGNATURE).also { owned.add(it) }
    try {
      val token = input("args_0")
      val position = input("args_1")
      var self = input("args_2")
      var nextSelf = output("output_1")
      val logits = output("output_0")
      val inputs = mutableMapOf("args_0" to token, "args_1" to position, "args_2" to self, "args_3" to cross)
      val outputs = mutableMapOf("output_0" to logits, "output_1" to nextSelf)
      val ids = mutableListOf(2, 0, 50004, 50008, 50001, 50010)
      val promptSize = ids.size
      val seen = BooleanArray(72256)
      ids.forEach { seen[it] = true }
      self.writeFloat(FloatArray(20 * 16 * 1030 * 64))
      for (pos in 0 until 1029) {
        token.writeInt(intArrayOf(ids[pos]))
        position.writeInt(intArrayOf(pos))
        model.run(inputs, outputs, SIGNATURE)
        val used = self
        self = nextSelf
        nextSelf = used
        inputs["args_2"] = self
        outputs["output_1"] = nextSelf
        if (pos < promptSize - 1) continue
        val scores = logits.readFloat()
        require(scores.size == seen.size)
        var best = 0
        var max = Float.NEGATIVE_INFINITY
        for (i in scores.indices) {
          val score = scores[i]
          check(score.isFinite()) { "Nonfinite decoder score at $i" }
          val adjusted = if (!seen[i]) score else if (score < 0) score * 1.1f else score / 1.1f
          if (adjusted > max) { best = i; max = adjusted }
        }
        val id = if (pos == 1028) 2 else best
        ids.add(id)
        seen[id] = true
        progress("D", ids.size - promptSize)
        written(ids)
        if (id == 2) break
      }
      return ids
    } finally { owned.asReversed().forEach { it.close() } }
  }
}
