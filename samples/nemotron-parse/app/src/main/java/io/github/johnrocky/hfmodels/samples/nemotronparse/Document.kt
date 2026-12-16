package io.github.johnrocky.hfmodels.samples.nemotronparse

import java.io.ByteArrayOutputStream
import java.io.File
import org.json.JSONObject

/** Inverse byte alphabet of the tokenizer.json ByteLevel decoder. */
class PageTokenizer(file: File) {
  private val bytes = HashMap<Int, ByteArray>()
  init {
    val data = JSONObject(file.readText())
    require(data.getJSONObject("decoder").getString("type") == "ByteLevel")
    val alphabet = HashMap<Char, Int>()
    var extra = 256
    for (b in 0..255) {
      val visible = b in 33..126 || b in 161..172 || b in 174..255
      alphabet[(if (visible) b else extra++).toChar()] = b
    }
    fun encoded(token: String): ByteArray {
      if (token.any { it !in alphabet }) return token.toByteArray(Charsets.UTF_8)
      return ByteArray(token.length) { alphabet.getValue(token[it]).toByte() }
    }
    val vocab = data.getJSONObject("model").getJSONObject("vocab")
    for (token in vocab.keys()) bytes[vocab.getInt(token)] = encoded(token)
    val added = data.getJSONArray("added_tokens")
    for (i in 0 until added.length()) {
      val token = added.getJSONObject(i)
      bytes[token.getInt("id")] = if (token.getBoolean("special")) byteArrayOf()
        else encoded(token.getString("content"))
    }
  }

  fun decode(ids: List<Int>): String {
    val out = ByteArrayOutputStream()
    for (id in ids) out.write(bytes.getValue(id))
    return out.toString("UTF-8")
  }
}

data class Block(val label: String, val box: List<Double>, val text: String)

/** Each closing corner and class completes a block. Emission order is reading order. */
object Layout {
  private val corner = Regex("""<x_([0-9]+(?:\.[0-9]+)?)><y_([0-9]+(?:\.[0-9]+)?)>""")
  private val category = Regex("""<class_([^>]+)>""")

  fun blocks(text: String, page: PageGeometry): List<Block> = buildList {
    var start: MatchResult? = null
    for (point in corner.findAll(text)) {
      val first = start
      val label = category.matchAt(text, point.range.last + 1)
      if (first == null) {
        start = point
      } else if (label != null) {
        val cls = label.groupValues[1]
        add(Block(if (cls == "Inline-formula") "Formula" else cls, listOf(
          page.photoX(first.groupValues[1].toDouble()), page.photoY(first.groupValues[2].toDouble()),
          page.photoX(point.groupValues[1].toDouble()), page.photoY(point.groupValues[2].toDouble())
        ), text.substring(first.range.last + 1, point.range.first)))
        start = null
      }
    }
  }
}
