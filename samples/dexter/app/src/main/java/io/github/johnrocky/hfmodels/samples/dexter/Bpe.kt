package io.github.johnrocky.hfmodels.samples.dexter

import java.io.File
import java.text.Normalizer
import org.json.JSONObject

/** The byte-level BPE encoder of the model's tokenizer.json: NFC, the split regex, byte-to-unicode, merges by rank. */
class Bpe(json: String) {
  private val vocab = HashMap<String, Int>()
  private val ranks = HashMap<String, Int>()
  private val added = ArrayList<String>()
  private val cache = HashMap<String, IntArray>()

  init {
    val root = JSONObject(json)
    val model = root.getJSONObject("model")
    val v = model.getJSONObject("vocab")
    for (k in v.keys()) vocab[k] = v.getInt(k)
    val merges = model.getJSONArray("merges")
    for (i in 0 until merges.length()) {
      val m = merges.get(i)
      val key = if (m is String) m else (m as org.json.JSONArray).let { it.getString(0) + " " + it.getString(1) }
      ranks[key] = i
    }
    val a = root.getJSONArray("added_tokens")
    for (i in 0 until a.length()) added += a.getJSONObject(i).getString("content")
  }

  /** Token ids of [text] without special tokens. Text that holds one of the tokenizer's added tokens is refused. */
  fun encode(text: String): IntArray {
    for (t in added) require(!text.contains(t)) { "The instruction cannot contain $t." }
    val out = ArrayList<Int>()
    val m = SPLIT.matcher(Normalizer.normalize(text, Normalizer.Form.NFC))
    while (m.find()) for (id in word(m.group())) out += id
    return out.toIntArray()
  }

  private fun word(piece: String): IntArray = cache.getOrPut(piece) {
    var parts = piece.toByteArray(Charsets.UTF_8).map { BYTES[it.toInt() and 0xff].toString() }.toMutableList()
    while (parts.size > 1) {
      var best = -1
      var bestRank = Int.MAX_VALUE
      for (i in 0 until parts.size - 1) {
        val r = ranks[parts[i] + " " + parts[i + 1]] ?: continue
        if (r < bestRank) { bestRank = r; best = i }
      }
      if (best < 0) break
      val a = parts[best]; val b = parts[best + 1]
      val merged = ArrayList<String>(parts.size)
      var i = 0
      while (i < parts.size) {
        if (i < parts.size - 1 && parts[i] == a && parts[i + 1] == b) { merged += a + b; i += 2 } else { merged += parts[i]; i++ }
      }
      parts = merged
    }
    IntArray(parts.size) { vocab[parts[it]] ?: error("No token for ${parts[it]}") }
  }

  companion object {
    fun load(file: File) = Bpe(file.readText())

    private const val SPLIT_RE =
      "(?i:'s|'t|'re|'ve|'m|'ll|'d)|[^\\r\\n\\p{L}\\p{N}]?[\\p{L}\\p{M}]+|\\p{N}| ?[^\\s\\p{L}\\p{M}\\p{N}]+[\\r\\n]*|\\s*[\\r\\n]+|\\s+(?!\\S)|\\s+"

    // \s must match Unicode white space, as in the reference tokenizer. The JVM needs UNICODE_CHARACTER_CLASS for that;
    // Android's regex engine (ICU) refuses the flag and its \s is Unicode white space already.
    private val SPLIT = runCatching {
      java.util.regex.Pattern.compile(SPLIT_RE, java.util.regex.Pattern.UNICODE_CHARACTER_CLASS)
    }.getOrElse { java.util.regex.Pattern.compile(SPLIT_RE) }

    /** GPT-2's byte-to-unicode table. */
    private val BYTES: CharArray = CharArray(256).also { t ->
      val keep = (33..126) + (161..172) + (174..255)
      var n = 0
      for (b in 0 until 256) t[b] = if (b in keep) b.toChar() else (256 + n++).toChar()
    }
  }
}
