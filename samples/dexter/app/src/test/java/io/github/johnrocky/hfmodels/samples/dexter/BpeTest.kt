package io.github.johnrocky.hfmodels.samples.dexter

import java.io.File
import org.json.JSONArray
import org.junit.Assert.assertArrayEquals
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Token ids from the Hugging Face tokenizers library (tok_cases.json) against this app's encoder. */
class BpeTest {
  @Test fun sameIdsAsTheReferenceTokenizer() {
    val tokenizer = File(System.getProperty("dexter.tokenizer") ?: "")
    assumeTrue("Pass -Pdexter.tokenizer=<tokenizer.json> to run this test", tokenizer.isFile)
    val bpe = Bpe.load(tokenizer)
    val cases = JSONArray(File(System.getProperty("dexter.fixtures"), "tok_cases.json").readText())
    for (i in 0 until cases.length()) {
      val c = cases.getJSONObject(i)
      val ids = c.getJSONArray("ids")
      assertArrayEquals(c.getString("text"), IntArray(ids.length()) { ids.getInt(it) }, bpe.encode(c.getString("text")))
    }
  }
}
