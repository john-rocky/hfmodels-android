package io.github.johnrocky.hfmodels.samples.dexter

import android.app.Activity
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.os.Bundle
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import java.io.File
import java.util.concurrent.Executors

/** The screenshot with the predicted point drawn on it. */
class ScreenView(context: Context) : ImageView(context) {
  var step: Step? = null
    set(value) { field = value; invalidate() }
  private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 6f; color = Color.rgb(230, 60, 40) }
  private val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(230, 60, 40) }

  init { adjustViewBounds = true; scaleType = ScaleType.FIT_CENTER }

  override fun onDraw(canvas: Canvas) {
    super.onDraw(canvas)
    val s = step ?: return
    val d = drawable ?: return
    val scale = minOf(width.toFloat() / d.intrinsicWidth, height.toFloat() / d.intrinsicHeight)
    val x = (width - d.intrinsicWidth * scale) / 2 + s.x * scale
    val y = (height - d.intrinsicHeight * scale) / 2 + s.y * scale
    canvas.drawCircle(x, y, 46f, ring)
    canvas.drawCircle(x, y, 5f, dot)
  }
}

class MainActivity : Activity() {
  private val worker = Executors.newSingleThreadExecutor()
  private lateinit var status: TextView
  private lateinit var result: TextView
  private lateinit var screenView: ScreenView
  private lateinit var instruction: EditText
  private lateinit var download: Button
  private lateinit var run: Button
  @Volatile private var dexter: Dexter? = null
  private var screen: Rgb? = null
  // Where the mouse cursor rests: the middle of the screen at first, then the last predicted point.
  private var cursor: Pair<Float, Float>? = null
  private var busy = false
  // Steps to predict without a tap, from the launch extras (a scripted run on a phone whose touch sounds are on).
  private var autoSteps = 0

  private val modelDir get() = File(filesDir, "dexter")

  override fun onCreate(state: Bundle?) {
    super.onCreate(state)
    val pad = (16 * resources.displayMetrics.density).toInt()
    val root = LinearLayout(this).apply {
      orientation = LinearLayout.VERTICAL
      setPadding(pad, pad * 2, pad, pad)
      setBackgroundColor(Color.rgb(250, 250, 250))
    }
    instruction = EditText(this).apply {
      hint = "What should the mouse do?"
      textSize = 20f
      setSingleLine()
      imeOptions = EditorInfo.IME_ACTION_GO
      setOnEditorActionListener { _, _, _ -> predict(); true }
    }
    run = Button(this).apply { text = "Find the next step"; setOnClickListener { predict() } }
    screenView = ScreenView(this)
    result = TextView(this).apply {
      textSize = 26f
      typeface = Typeface.DEFAULT_BOLD
      gravity = Gravity.CENTER
      setTextColor(Color.rgb(30, 30, 30))
    }
    status = TextView(this).apply { textSize = 14f; setTextColor(Color.rgb(110, 110, 110)) }
    download = Button(this).apply { text = "Download model"; setOnClickListener { prepare(true) } }
    val examples = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
    for ((label, file) in listOf("Example 1" to "apply", "Example 2" to "update")) {
      examples.addView(Button(this).apply { text = label; setOnClickListener { example(file) } })
    }
    root.addView(instruction)
    root.addView(run)
    root.addView(screenView, LinearLayout.LayoutParams(-1, -2).apply { topMargin = pad })
    root.addView(result, LinearLayout.LayoutParams(-1, -2).apply { topMargin = pad })
    root.addView(examples)
    root.addView(download)
    root.addView(status)
    setContentView(root)
    // Launch extras for a scripted run: --es example apply|update, --ez download true, --ei steps N.
    example(intent.getStringExtra("example") ?: "apply")
    autoSteps = intent.getIntExtra("steps", 0)
    prepare(intent.getBooleanExtra("download", false))
  }

  private fun example(name: String) {
    if (busy) return
    val bitmap = assets.open("examples/$name.png").use { BitmapFactory.decodeStream(it) }
    show(bitmap)
    instruction.setText(assets.open("examples/$name.txt").bufferedReader().readText().trim())
  }

  private fun show(bitmap: Bitmap) {
    val w = bitmap.width
    val h = bitmap.height
    val px = IntArray(w * h).also { bitmap.getPixels(it, 0, w, 0, 0, w, h) }
    val data = ByteArray(w * h * 3)
    for (i in px.indices) {
      data[i * 3] = (px[i] shr 16).toByte()
      data[i * 3 + 1] = (px[i] shr 8).toByte()
      data[i * 3 + 2] = px[i].toByte()
    }
    screen = Rgb(w, h, data)
    screenView.setImageBitmap(bitmap)
    screenView.step = null
    result.text = ""
    cursor = null
  }

  private fun prepare(fetch: Boolean) {
    if (busy) return
    if (!fetch && !ModelFiles.present(modelDir)) {
      status.text = "Tap Download model (${ModelFiles.totalBytes / 1_000_000} MB). Keep the app open while it downloads."
      setBusy(false)
      return
    }
    setBusy(true)
    worker.execute {
      try {
        ModelFiles.prepare(modelDir, fetch) { s -> runOnUiThread { status.text = s } }
        runOnUiThread { status.text = "Loading the model" }
        if (dexter == null) dexter = Dexter(modelDir)
        runOnUiThread {
          status.text = "Model ready"
          download.visibility = View.GONE
          setBusy(false)
          if (autoSteps > 0) predict()
        }
      } catch (e: Throwable) {
        runOnUiThread { status.text = (e.cause ?: e).toString(); setBusy(false) }
      }
    }
  }

  private fun predict() {
    val d = dexter ?: return
    val s = screen ?: return
    if (busy) return
    val text = instruction.text.toString()
    setBusy(true)
    screenView.step = null
    result.text = ""
    status.text = "Looking at the screen"
    worker.execute {
      try {
        val (cx, cy) = cursor ?: (s.width / 2f to s.height / 2f)
        val step = d.predict(s, text, cx, cy)
        Log.i("dexter", "step x=${step.x} y=${step.y} action=${step.action} status=${step.status}")
        runOnUiThread {
          screenView.step = step
          cursor = step.x to step.y
          // "up" = the pointer moves there with no button pressed
          val action = if (step.action == "up") "move" else step.action.replace('_', ' ')
          result.text = "$action · ${step.status.replace('_', ' ')}"
          status.text = "Point (${step.x.toInt()}, ${step.y.toInt()}). The app clicks nothing; tap again for the step after it, with the cursor moved there."
          setBusy(false)
          if (autoSteps > 0 && --autoSteps > 0) screenView.postDelayed({ predict() }, 4000)
        }
      } catch (e: Throwable) {
        runOnUiThread { status.text = (e.cause ?: e).toString(); autoSteps = 0; setBusy(false) }
      }
    }
  }

  private fun setBusy(value: Boolean) {
    busy = value
    run.isEnabled = !value && dexter != null
    download.isEnabled = !value
    screenView.keepScreenOn = value
  }

  override fun onDestroy() {
    worker.execute { dexter?.close(); dexter = null }
    worker.shutdown()
    super.onDestroy()
  }
}
