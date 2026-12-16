package io.github.johnrocky.hfmodels.samples.unlimitedocr

import android.content.ContentResolver
import android.graphics.ColorSpace
import android.graphics.ImageDecoder
import android.net.Uri
import kotlin.math.max

internal object PhotoImport {
  data class PreparedPage(val png: ByteArray, val bounds: PagePixelBounds)

  fun prepare(resolver: ContentResolver, uri: Uri): PreparedPage {
    // ImageDecoder applies the orientation from the source metadata before returning pixels.
    val bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(resolver, uri)) { decoder, info, _ ->
      decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
      decoder.setTargetColorSpace(ColorSpace.get(ColorSpace.Named.SRGB))
      decoder.setUnpremultipliedRequired(true)
      val width = info.size.width.toLong()
      val height = info.size.height.toLong()
      var sample = 1
      while ((width / sample) * (height / sample) > 16_000_000 || max(width, height) / sample > 8192) {
        sample *= 2
      }
      if (sample > 1) decoder.setTargetSampleSize(sample)
    }
    val picture = try {
      val pixels = ByteArray(bitmap.width * bitmap.height * 3)
      val row = IntArray(bitmap.width)
      var offset = 0
      for (y in 0 until bitmap.height) {
        bitmap.getPixels(row, 0, row.size, 0, y, row.size, 1)
        for (color in row) {
          pixels[offset++] = (color shr 16).toByte()
          pixels[offset++] = (color shr 8).toByte()
          pixels[offset++] = color.toByte()
        }
      }
      Rgb(bitmap.width, bitmap.height, pixels)
    } finally {
      bitmap.recycle()
    }
    val padded = PagePad.pad(picture)
    return PreparedPage(PagePad.png(padded.picture), padded.bounds)
  }
}
