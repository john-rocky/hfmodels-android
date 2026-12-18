package io.github.johnrocky.hfmodels.samples.dexter

import java.io.File

/** One loaded model: the tables and tokenizer on the CPU, the three graphs on the GPU. */
class Dexter(dir: File) : AutoCloseable {
  private val tables = Tables(File(dir, "tables.safetensors"))
  private val bpe = Bpe.load(File(dir, "processor/tokenizer.json"))
  private val stateProj = Linear(tables, "state_proj")
  private val headTokens = tables.read("heads.head_tokens.weight")
  private val inv = tables.read("inv")
  private val heads = Heads(tables)
  private var handle = Native.open(dir.absolutePath)

  /** The next step for [instruction] on [screen], with the cursor resting at ([cursorX], [cursorY]) in pixels. */
  fun predict(screen: Rgb, instruction: String, cursorX: Float = screen.width / 2f, cursorY: Float = screen.height / 2f): Step {
    require(instruction.isNotBlank()) { "Type an instruction." }
    val full = if (screen.width == 1920 && screen.height == 1080) screen else screen.resize(1920, 1080)
    val states = restingStates((cursorX / screen.width).coerceIn(0f, 1f), (cursorY / screen.height).coerceIn(0f, 1f))
    val (origin, box) = fovea(states)
    val crop = full.crop(origin[0], origin[1], 224, 224).resize(672, 672)
    val small = full.resize(960, 512)
    val frame = patchify(small, small)
    val fov = patchify(crop, crop)
    val m = layout(bpe, stateProj, states, instruction, box)
    val x = inputs(m, tables, headTokens, inv)
    check(handle != 0L) { "The model is closed." }
    val hidden = Native.run(handle, frame, fov, x.embeds, x.cos, x.sin, x.valid, x.frameAt, x.foveaAt)
    return heads.predict(hidden, m, screen.width, screen.height)
  }

  override fun close() {
    if (handle != 0L) { Native.close(handle); handle = 0L }
    tables.close()
  }
}
