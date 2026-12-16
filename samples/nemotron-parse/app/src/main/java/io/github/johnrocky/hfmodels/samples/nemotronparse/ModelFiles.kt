package io.github.johnrocky.hfmodels.samples.nemotronparse

import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

data class AssetSpec(val path: String, val bytes: Long, val sha256: String)

object ModelFiles {
  private const val BASE = "https://huggingface.co/litert-community/NVIDIA-Nemotron-Parse-2.0/resolve/main/"
  val specs = listOf(
    AssetSpec("graphs/E2.tflite", 2633075168L, "85765554a3df623dd183b10e4dbf745c8596325cd96f89c9ecd50d47b4812d8a"),
    AssetSpec("graphs/X.tflite", 83982532L, "ea367a714699d3071e056a7351ac884333ef401573d18702f730042a1f5402bc"),
    AssetSpec("graphs/D.tflite", 884053756L, "351a387185dc7ab86e98c5bd475a26e54fb4daeebf3bc840fdc7aa7f09faa136"),
    AssetSpec("scripts/tokenizer.json", 7580523L, "0eb85625af305756051f5a470977eed1c510f799d5cf40e16849ee8cb6a7bfd4")
  )
  private val checked = mutableMapOf<String, Pair<Long, Long>>()

  fun present(dir: File) = specs.all { File(dir, it.path).length() == it.bytes }

  @Synchronized fun prepare(dir: File, download: Boolean, status: (String) -> Unit) {
    for (spec in specs) {
      val file = File(dir, spec.path)
      val stamp = file.length() to file.lastModified()
      if (file.length() == spec.bytes) {
        if (checked[file.path] == stamp) continue
        status("Verifying ${file.name}")
        if (digest(file) == spec.sha256) { checked[file.path] = stamp; continue }
      }
      check(download) { "Tap Download model to fetch or repair ${file.name}." }
      file.parentFile!!.mkdirs()
      val part = File(file.parentFile, file.name + ".part")
      if (part.length() > spec.bytes) check(part.delete())
      if (part.length() < spec.bytes) fetch(part, spec, status)
      status("Verifying ${file.name}")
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
      check(received == spec.bytes) { "Download interrupted. Tap Download model to resume." }
    } finally { http.disconnect() }
  }

  private fun digest(file: File): String {
    val hash = MessageDigest.getInstance("SHA-256")
    file.inputStream().use { input ->
      val buffer = ByteArray(1024 * 1024)
      while (true) {
        val n = input.read(buffer)
        if (n < 0) break
        hash.update(buffer, 0, n)
      }
    }
    return hash.digest().joinToString("") { "%02x".format(it) }
  }
}
