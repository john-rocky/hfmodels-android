package io.github.johnrocky.hfmodels.samples.dexter

import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

data class AssetSpec(val path: String, val bytes: Long, val sha256: String)

/** The model files, downloaded from the model page at a fixed commit and checked by SHA-256. */
object ModelFiles {
  const val REPO = "mlboydaisuke/Dexter-1-0.8B-LiteRT"
  const val COMMIT = "04bca04c2b948153e6475ff8067accd8d26ba7ad"
  private const val BASE = "https://huggingface.co/$REPO/resolve/$COMMIT/"
  val specs = listOf(
    AssetSpec("vision_frame.tflite", 204466560L, "4478f69a6a111b73adf0da0823d4e112d1cd468c656168345274d5a5c83526d0"),
    AssetSpec("vision_fovea.tflite", 203947392L, "caabe0435a34a38c449d66d3c3d7e66aa4e1260cbf342cb654c6c16727d1abe3"),
    AssetSpec("backbone.tflite", 1013123520L, "c08464e6142ede414ceabf6e420c0b037309ed5b8899f79daea654cbd1f97e6f"),
    AssetSpec("tables.safetensors", 1034646704L, "7096896a7252f900810b8935beb0d40e46c064ab64b95035992f272b2c63f8ea"),
    AssetSpec("processor/tokenizer.json", 12807982L, "5f9e4d4901a92b997e463c1f46055088b6cca5ca61a6522d1b9f64c4bb81cb42"),
  )
  val totalBytes = specs.sumOf { it.bytes }
  private val checked = mutableMapOf<String, Pair<Long, Long>>()

  fun present(dir: File) = specs.all { File(dir, it.path).length() == it.bytes }

  @Synchronized fun prepare(dir: File, download: Boolean, status: (String) -> Unit) {
    for (spec in specs) {
      val file = File(dir, spec.path)
      val stamp = file.length() to file.lastModified()
      if (file.length() == spec.bytes) {
        if (checked[file.path] == stamp) continue
        status("Checking ${file.name}")
        if (digest(file) == spec.sha256) { checked[file.path] = stamp; continue }
      }
      check(download) { "Tap Download model to fetch or repair ${file.name}." }
      file.parentFile!!.mkdirs()
      val part = File(file.parentFile, file.name + ".part")
      if (part.length() > spec.bytes) check(part.delete())
      if (part.length() < spec.bytes) fetch(part, spec, status)
      status("Checking ${file.name}")
      if (part.length() != spec.bytes || digest(part) != spec.sha256) {
        check(part.delete())
        error("Checksum failed for ${file.name}. Tap Download model to retry.")
      }
      check(part.renameTo(file)) { "Cannot install ${file.name}" }
      checked[file.path] = file.length() to file.lastModified()
    }
  }

  private fun fetch(part: File, spec: AssetSpec, status: (String) -> Unit) {
    val offset = part.length()
    val http = URL(BASE + spec.path).openConnection() as HttpURLConnection
    try {
      http.connectTimeout = 20000
      http.readTimeout = 60000
      http.setRequestProperty("Accept-Encoding", "identity")
      if (offset > 0) http.setRequestProperty("Range", "bytes=$offset-")
      val append = when (val code = http.responseCode) {
        200 -> false
        206 -> {
          check(http.getHeaderField("Content-Range") == "bytes $offset-${spec.bytes - 1}/${spec.bytes}") {
            "Unexpected byte range for ${spec.path}"
          }
          true
        }
        else -> error("Download of ${spec.path} returned HTTP $code")
      }
      var received = if (append) offset else 0L
      var lastUpdate = -1L
      http.inputStream.use { input -> FileOutputStream(part, append).use { output ->
        val buffer = ByteArray(256 * 1024)
        while (true) {
          if (Thread.currentThread().isInterrupted) throw InterruptedException()
          val count = input.read(buffer)
          if (count < 0) break
          received += count
          check(received <= spec.bytes) { "Download exceeds expected size" }
          output.write(buffer, 0, count)
          if (received / 1048576 != lastUpdate) {
            lastUpdate = received / 1048576
            status("Downloading ${part.nameWithoutExtension} · $lastUpdate / ${spec.bytes / 1048576} MiB")
          }
        }
      } }
    } finally {
      http.disconnect()
    }
  }

  fun digest(file: File): String {
    val md = MessageDigest.getInstance("SHA-256")
    file.inputStream().use { input ->
      val buffer = ByteArray(1 shl 20)
      while (true) { val n = input.read(buffer); if (n < 0) break; md.update(buffer, 0, n) }
    }
    return md.digest().joinToString("") { "%02x".format(it) }
  }
}
