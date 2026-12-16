package io.github.johnrocky.hfmodels.samples.unlimitedocr

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.provider.MediaStore
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import java.io.File
import kotlin.math.roundToInt
import org.json.JSONObject

class MainActivity : Activity() {
  private lateinit var models: Spinner
  private lateinit var choose: Button
  private lateinit var read: Button
  private lateinit var photo: PagePreview
  private lateinit var status: TextView
  private lateinit var timing: TextView
  private lateinit var showText: Button
  private lateinit var fullWidth: Button
  private lateinit var output: TextView
  private lateinit var reading: TextView
  private lateinit var readingCard: LinearLayout
  private var streaming = false
  private var showingText = false
  private var page: ByteArray? = null
  private val modelOwner = Any()
  private val rawStream = StringBuilder()
  private var takeInput: String? = null
  private var takeRunsLeft = 0
  private var takeRun = 0
  private var ticker: Runnable? = null

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    buildScreen()
    if (savedInstanceState == null) startTakeMode(intent)
  }

  override fun onDestroy() {
    ModelHost.release(modelOwner)
    super.onDestroy()
  }

  /**
   * Hands-free run for recording without touching the phone:
   * `--es input <file in the app's files dir> --es model v1|v2 --ez autostart true [--ei runs N]`.
   * Each read writes one JSON line to files/last-read.json and logcat (tag UnlimitedOCRTake).
   */
  private fun startTakeMode(intent: Intent) {
    val input = intent.getStringExtra("input") ?: return
    val file = File(input).let { if (it.isAbsolute) it else File(filesDir, input) }.canonicalFile
    if (!file.toPath().startsWith(filesDir.canonicalFile.toPath()) || !file.isFile) {
      status.text = "Take mode reads only a photo inside the app's files directory."
      return
    }
    when (intent.getStringExtra("model")?.lowercase()) {
      "v1" -> models.setSelection(OcrModel.V1.ordinal)
      "v2" -> models.setSelection(OcrModel.V2.ordinal)
    }
    takeInput = file.path
    takeRunsLeft = if (intent.getBooleanExtra("autostart", false)) intent.getIntExtra("runs", 1).coerceAtLeast(1) else 0
    loadPhoto(Uri.fromFile(file))
  }

  @Suppress("DEPRECATION")
  private fun pickPhoto() {
    try {
      startActivityForResult(Intent(MediaStore.ACTION_PICK_IMAGES).setType("image/*"), PICK_PHOTO)
    } catch (_: ActivityNotFoundException) {
      status.text = "The Android photo picker is unavailable on this device."
    }
  }

  @Deprecated("Uses the platform Activity result API for the Android photo picker.")
  override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
    super.onActivityResult(requestCode, resultCode, data)
    if (requestCode != PICK_PHOTO || resultCode != RESULT_OK) return
    val uri = data?.data ?: return
    takeRunsLeft = 0
    takeInput = null
    loadPhoto(uri)
  }

  private fun loadPhoto(uri: Uri) {
    page = null
    clearReadResult()
    photo.setPage(null)
    runWorker("Preparing photo…", {
      val prepared = PhotoImport.prepare(contentResolver, uri)
      val bitmap = checkNotNull(BitmapFactory.decodeByteArray(prepared.png, 0, prepared.png.size)) {
        "Could not display the selected photo."
      }
      prepared to bitmap
    }) { (prepared, bitmap) ->
      page = prepared.png
      photo.setPage(bitmap, prepared.bounds)
      updateResultView()
      status.text = "Photo ready. Tap Read page."
      nextTakeRun(1500)
    }
  }

  private fun nextTakeRun(delayMs: Long) {
    if (takeRunsLeft <= 0) return
    takeRunsLeft--
    // Clear the previous result first, so the next read starts from the plain page.
    if (delayMs > 2000) read.postDelayed({ if (!isDestroyed) clearReadResult() }, delayMs - 1500)
    read.postDelayed({
      if (isDestroyed || !read.isEnabled) return@postDelayed
      // Show the press a finger would make, then run the same path as a tap.
      read.isPressed = true
      read.postDelayed({
        read.isPressed = false
        if (!isDestroyed) readPhoto()
      }, 220)
    }, delayMs)
  }

  private fun readPhoto() {
    val tappedAt = SystemClock.elapsedRealtimeNanos()
    val png = page ?: return
    val model = OcrModel.entries[models.selectedItemPosition]
    clearReadResult()
    val tapMillis = SystemClock.elapsedRealtime()
    val secondsTicker = object : Runnable {
      override fun run() {
        if (isDestroyed || timing.visibility == View.VISIBLE) return
        status.text = "Reading on this phone's CPU… ${(SystemClock.elapsedRealtime() - tapMillis) / 1000} s"
        status.postDelayed(this, 1000)
      }
    }
    ticker = secondsTicker
    status.postDelayed(secondsTicker, 1000)
    runWorker("Checking ${model.displayName}…", {
      ModelHost.read(modelOwner, applicationContext.filesDir, model, png, tappedAt, onVerified = {
        runOnUiThread { if (!isDestroyed && !status.text.endsWith(" s")) status.text = "Reading on this phone's CPU…" }
      }, onChunk = { text, boxes ->
        runOnUiThread {
          if (!isDestroyed) {
            if (!streaming) {
              streaming = true
              updateResultView()
            }
            rawStream.append(text)
            output.append(text)
            reading.text = CleanText.of(rawStream.toString())
            if (boxes.isNotEmpty()) photo.boxes = photo.boxes + boxes
          }
        }
      })
    }) { result ->
      stopTicker()
      endStream()
      status.text = if (result.text.isBlank()) "${model.displayName} returned no text." else "Read with ${model.displayName}."
      timing.text = "${result.timing} · on this phone's CPU · offline"
      timing.visibility = View.VISIBLE
      output.text = result.text
      reading.text = CleanText.of(result.text)
      photo.boxes = LayoutBoxes.parse(result.text)
      updateResultView()
      takeInput?.let { input ->
        takeRun++
        val record = JSONObject().apply {
          put("input_file", input)
          put("model", model.displayName)
          put("run", takeRun)
          put("timing", result.timing)
          put("boxes", photo.boxes.size)
          put("text", result.text)
        }.toString()
        File(filesDir, "last-read.json").writeText("$record\n")
        Log.i("UnlimitedOCRTake", record.take(3800))
        nextTakeRun(4000)
      }
    }
  }

  /** Stops the seconds count, so it cannot write over the result line or an error. */
  private fun stopTicker() {
    ticker?.let(status::removeCallbacks)
    ticker = null
  }

  private fun endStream() {
    streaming = false
    output.scrollTo(0, 0)
  }

  private fun clearReadResult() {
    endStream()
    rawStream.setLength(0)
    output.text = ""
    reading.text = ""
    timing.visibility = View.GONE
    photo.boxes = emptyList()
    photo.showLabels = true
    showingText = false
    updateResultView()
  }

  private fun updateResultView() {
    val hasResult = timing.visibility == View.VISIBLE
    showText.visibility = if (hasResult) View.VISIBLE else View.GONE
    showText.text = if (showingText) "Show page" else "Show raw output"
    fullWidth.visibility = if (hasResult && !showingText && photo.boxes.isNotEmpty()) View.VISIBLE else View.GONE
    fullWidth.text = if (photo.showLabels) "Full-width page" else "Show labels"
    photo.visibility = if (page != null && !showingText) View.VISIBLE else View.GONE
    output.visibility = if (showingText) View.VISIBLE else View.GONE
    readingCard.visibility = if ((streaming || hasResult) && !showingText) View.VISIBLE else View.GONE
  }

  private fun <T> runWorker(message: String, work: () -> T, show: (T) -> Unit) {
    setBusy(true)
    status.text = message
    ModelHost.worker.execute {
      val result = runCatching(work)
      runOnUiThread {
        if (!isDestroyed) {
          result.fold(
            onSuccess = show,
            onFailure = {
              stopTicker()
              clearReadResult()
              status.text = it.message ?: "The operation failed."
            },
          )
          setBusy(false)
        }
      }
    }
  }

  private fun setBusy(busy: Boolean) {
    models.isEnabled = !busy
    choose.isEnabled = !busy
    read.isEnabled = !busy && page != null
    read.alpha = if (read.isEnabled) 1f else 0.45f
  }

  private fun rounded(color: Int, radius: Int, stroke: Int? = null) = GradientDrawable().apply {
    setColor(color)
    cornerRadius = dp(radius).toFloat()
    if (stroke != null) setStroke(dp(1), stroke)
  }

  private fun buildScreen() {
    window.statusBarColor = SCREEN
    window.navigationBarColor = SCREEN
    val content = LinearLayout(this).apply {
      orientation = LinearLayout.VERTICAL
      setPadding(0, dp(8), 0, dp(16))
    }
    val root = ScrollView(this).apply {
      setBackgroundColor(SCREEN)
      addView(content)
      setOnApplyWindowInsetsListener { view, insets ->
        val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
        view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
        WindowInsets.CONSUMED
      }
    }
    val header = LinearLayout(this).apply {
      gravity = Gravity.CENTER_VERTICAL
      addView(TextView(this@MainActivity).apply {
        text = "Page Reader"
        textSize = 20f
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(INK)
      }, LinearLayout.LayoutParams(0, -2, 1f))
      addView(TextView(this@MainActivity).apply {
        text = "ON-DEVICE · NO NETWORK"
        textSize = 11f
        typeface = Typeface.DEFAULT_BOLD
        letterSpacing = 0.08f
        setTextColor(ACCENT)
        background = rounded(Color.TRANSPARENT, 12, ACCENT)
        setPadding(dp(10), dp(4), dp(10), dp(4))
      })
    }
    models = Spinner(this).apply {
      id = MODEL_SELECTOR_ID
      contentDescription = "OCR model"
      adapter = object : ArrayAdapter<String>(
        this@MainActivity, android.R.layout.simple_spinner_item, OcrModel.entries.map { it.displayName },
      ) {
        override fun getView(position: Int, convertView: View?, parent: android.view.ViewGroup): View =
          (super.getView(position, convertView, parent) as TextView).apply { setTextColor(GREY) }
      }.also { it.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }
    }
    choose = Button(this, null, android.R.attr.borderlessButtonStyle).apply {
      text = "Choose photo"
      isAllCaps = false
      setTextColor(GREY)
      isSoundEffectsEnabled = false
      setOnClickListener { pickPhoto() }
    }
    read = Button(this, null, android.R.attr.borderlessButtonStyle).apply {
      text = "Read page"
      isAllCaps = false
      textSize = 17f
      typeface = Typeface.DEFAULT_BOLD
      setTextColor(Color.rgb(8, 30, 20))
      background = android.graphics.drawable.StateListDrawable().apply {
        addState(intArrayOf(android.R.attr.state_pressed), rounded(Color.rgb(160, 245, 205), 26))
        addState(intArrayOf(), rounded(ACCENT, 26))
      }
      minHeight = dp(52)
      isSoundEffectsEnabled = false
      isEnabled = false
      setOnClickListener {
        takeRunsLeft = 0
        readPhoto()
      }
    }
    photo = PagePreview(this).apply {
      contentDescription = "Selected page"
    }
    status = TextView(this).apply {
      text = "Choose a photo of a page."
      setTextColor(GREY)
      accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
    }
    timing = TextView(this).apply {
      visibility = View.GONE
      textSize = 15f
      typeface = Typeface.DEFAULT_BOLD
      setTextColor(ACCENT)
    }
    showText = Button(this, null, android.R.attr.borderlessButtonStyle).apply {
      isAllCaps = false
      setTextColor(GREY)
      isSoundEffectsEnabled = false
      setOnClickListener {
        showingText = !showingText
        updateResultView()
      }
    }
    fullWidth = Button(this, null, android.R.attr.borderlessButtonStyle).apply {
      isAllCaps = false
      setTextColor(GREY)
      isSoundEffectsEnabled = false
      setOnClickListener {
        photo.showLabels = !photo.showLabels
        updateResultView()
      }
    }
    output = TextView(this).apply {
      setTextIsSelectable(true)
      setTextColor(INK)
      typeface = Typeface.MONOSPACE
    }
    reading = TextView(this).apply {
      setTextIsSelectable(true)
      setTextColor(INK)
      textSize = 16f
      typeface = Typeface.SERIF
      setLineSpacing(0f, 1.0f)
    }
    readingCard = LinearLayout(this).apply {
      orientation = LinearLayout.VERTICAL
      background = rounded(CARD, 18)
      setPadding(dp(14), dp(10), dp(14), dp(12))
      addView(TextView(this@MainActivity).apply {
        text = "TEXT FROM THE PAGE"
        textSize = 12f
        typeface = Typeface.DEFAULT_BOLD
        letterSpacing = 0.12f
        setTextColor(GREY)
      })
      addView(reading)
    }
    val buttons = LinearLayout(this).apply {
      gravity = Gravity.CENTER_VERTICAL
      addView(models, LinearLayout.LayoutParams(0, -2, 1f))
      addView(choose)
    }
    for (view in listOf(header, buttons, photo, status, timing, readingCard, read, showText, fullWidth, output)) {
      content.addView(view, LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT,
      ).apply {
        if (view !== photo) setMargins(dp(16), dp(4), dp(16), dp(4))
      })
    }
    updateResultView()
    setContentView(root)
  }

  private fun dp(value: Int) = (value * resources.displayMetrics.density).roundToInt()

  private companion object {
    const val PICK_PHOTO = 1
    const val MODEL_SELECTOR_ID = 2
    val SCREEN = Color.rgb(14, 20, 18)
    val CARD = Color.rgb(25, 34, 30)
    val INK = Color.rgb(240, 245, 242)
    val GREY = Color.rgb(139, 156, 149)
    val ACCENT = Color.rgb(46, 214, 140)
  }
}
