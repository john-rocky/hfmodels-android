package io.github.johnrocky.hfmodels.samples.dexter

/** The three graphs on the phone's GPU (dexter_jni.cc). */
object Native {
  init { System.loadLibrary("dexter") }
  @JvmStatic external fun open(dir: String): Long
  @JvmStatic external fun run(handle: Long, frame: FloatArray, fovea: FloatArray, embeds: FloatArray, cos: FloatArray,
                              sin: FloatArray, valid: FloatArray, frameAt: Int, foveaAt: Int): FloatArray
  @JvmStatic external fun close(handle: Long)
}
