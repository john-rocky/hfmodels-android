package io.github.johnrocky.hfmodels.samples.unlimitedocr

/** Turns the model's layout-tagged reply into plain reading text, also while it is still streaming. */
internal object CleanText {
  private val v1Header = Regex("<\\|det\\|>[^<]*<\\|/det\\|>")
  private val v2Header = Regex("<BLOCK>[^<\\[]*(?:<LEVEL\\d+>)?\\s*(?:\\[[^\\]]*\\])?<FORK>")
  private val cellBreak = Regex("</t[dh]>\\s*<t[dh][^>]*>")
  private val tag = Regex("<[^>]*>")

  fun of(raw: String): String {
    var text = raw
    // Hide a block header that has not finished streaming yet.
    val openV1 = text.lastIndexOf("<|det|>")
    if (openV1 >= 0 && text.indexOf("<|/det|>", openV1) < 0) text = text.substring(0, openV1)
    val openV2 = text.lastIndexOf("<BLOCK>")
    if (openV2 >= 0 && text.indexOf("<FORK>", openV2) < 0) text = text.substring(0, openV2)
    val openTag = text.lastIndexOf('<')
    if (openTag >= 0 && text.indexOf('>', openTag) < 0) text = text.substring(0, openTag)
    text = v1Header.replace(text, "\n")
    text = v2Header.replace(text, "\n")
    // One table row per line, its cells parted by a bar.
    text = cellBreak.replace(text, " | ").replace("</tr>", "\n")
    text = tag.replace(text, " ")
    return text.lines().map { it.trim().replace(Regex(" {2,}"), " ") }.filter { it.isNotEmpty() }.joinToString("\n")
  }
}
