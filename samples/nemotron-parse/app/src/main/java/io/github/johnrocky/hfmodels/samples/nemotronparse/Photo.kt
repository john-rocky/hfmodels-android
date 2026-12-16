package io.github.johnrocky.hfmodels.samples.nemotronparse

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import java.io.File
import java.io.InputStream

sealed class PageInput(val name: String) {
  abstract fun open(context: Context): InputStream
  class Example(name: String) : PageInput(name) {
    init { require(name in listOf("rain-gauge.png", "table.png")) }
    override fun open(context: Context) = context.assets.open("examples/$name")
  }
  class Local(private val file: File) : PageInput(file.name) {
    override fun open(context: Context) = file.inputStream()
  }
  class Picked(private val uri: Uri) : PageInput("photo") {
    override fun open(context: Context) = checkNotNull(context.contentResolver.openInputStream(uri))
  }

  fun read(context: Context): Pair<Bitmap, RgbPage> {
    val magic = open(context).use { java.io.DataInputStream(it).readLong() }
    val png = if (magic == -8552249625308161526L) open(context).use { RgbPage.png(it) } else null
    val original = png?.let { Bitmap.createBitmap(it.argb, it.width, it.height, Bitmap.Config.ARGB_8888) }
      ?: open(context).use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply {
        inPreferredConfig = Bitmap.Config.ARGB_8888
        inScaled = false
      }) } ?: error("This photo could not be decoded.")
    val orientation = open(context).use { ExifInterface(it) }
    val rotate = orientation.rotationDegrees
    val flip = orientation.isFlipped
    if (rotate == 0 && !flip && png != null) return original to png
    val bitmap = if (rotate == 0 && !flip) original else {
      val matrix = Matrix().apply {
        if (flip) postScale(-1f, 1f)
        postRotate(rotate.toFloat())
      }
      Bitmap.createBitmap(original, 0, 0, original.width, original.height, matrix, false)
        .also { if (it !== original) original.recycle() }
    }
    val pixels = IntArray(Math.multiplyExact(bitmap.width, bitmap.height))
    bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
    return bitmap to RgbPage(bitmap.width, bitmap.height, pixels)
  }
}
