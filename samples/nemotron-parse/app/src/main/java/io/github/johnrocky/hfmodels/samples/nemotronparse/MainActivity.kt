package io.github.johnrocky.hfmodels.samples.nemotronparse

import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.os.SystemClock
import android.view.View
import android.widget.*
import androidx.activity.ComponentActivity
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.core.content.FileProvider
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import java.io.File

class MainActivity : ComponentActivity() {
  private val session: PageSession by viewModels()
  private lateinit var column: LinearLayout
  private lateinit var scroll: ScrollView
  private lateinit var status: TextView
  private lateinit var storage: TextView
  private lateinit var download: Button
  private lateinit var output: LinearLayout
  private val actions = mutableListOf<Button>()
  private var drawn: PageResult? = null
  private val tick = object : Runnable {
    override fun run() {
      session.state.value?.let(::showStatus)
      if (session.state.value?.busy == true) status.postDelayed(this, 500)
    }
  }

  private var modelsPresent = false
  private val checkWhileOpen = object : Runnable {
    override fun run() {
      if (session.state.value?.busy != true) refreshModelControls()
      storage.postDelayed(this, 1000)
    }
  }

  private val picker = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
    refreshModelControls()
    if (uri != null && modelsPresent) session.parse(PageInput.Picked(uri))
  }
  private val cameraFile get() = File(cacheDir, "camera/page.jpg")
  private val camera = registerForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
    if (ok) session.parse(PageInput.Local(cameraFile))
  }

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    WindowCompat.setDecorFitsSystemWindows(window, false)
    val root = FrameLayout(this)
    ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
      val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
      view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
      insets
    }
    setContentView(root)
    scroll = ScrollView(this)
    root.addView(scroll)
    column = LinearLayout(this).apply {
      orientation = LinearLayout.VERTICAL
      setPadding(dp(16), dp(12), dp(16), dp(24))
    }
    scroll.addView(column)
    column.addView(label("Nemotron Parse", 28, true))
    column.addView(label("Reads a page with NVIDIA Nemotron Parse 2.0", 16))
    val backendRow = row()
    backendRow.addView(label("Backend", 16))
    backendRow.addView(Spinner(this).apply {
      contentDescription = "Inference backend"
      adapter = object : ArrayAdapter<String>(this@MainActivity, android.R.layout.simple_spinner_dropdown_item,
        listOf("CPU · 8 threads", "GPU · unavailable")) {
        override fun areAllItemsEnabled() = false
        override fun isEnabled(position: Int) = position == 0
        override fun getDropDownView(position: Int, convertView: View?, parent: android.view.ViewGroup): View =
          super.getDropDownView(position, convertView, parent).also { it.isEnabled = isEnabled(position); it.alpha = if (position == 0) 1f else 0.5f }
      }
    })
    storage = label("", 15)
    column.addView(storage)
    download = button(column, "Download model") { session.download() }
    val photos = row()
    button(photos, "Choose photo") { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
    button(photos, "Take photo") {
      cameraFile.parentFile!!.mkdirs()
      try { camera.launch(FileProvider.getUriForFile(this, "$packageName.photos", cameraFile)) }
      catch (_: android.content.ActivityNotFoundException) { status.text = "Camera unavailable." }
    }
    column.addView(label("Example pages", 17, true))
    val examples = row()
    button(examples, "Rain gauge") { session.parse(PageInput.Example("rain-gauge.png")) }
    button(examples, "Harbor table") { session.parse(PageInput.Example("table.png")) }
    status = label("", 16)
    column.addView(status)
    output = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    column.addView(output)
    session.state.observe(this) { view ->
      if (view.busy) updateActions(true) else refreshModelControls()
      scroll.keepScreenOn = view.busy   // a download or a page takes minutes
      status.removeCallbacks(tick)
      showStatus(view)
      if (view.busy) status.postDelayed(tick, 500)
      if (view.result !== drawn) drawPage(view.result)
    }
    if (savedInstanceState == null) autorun(intent)
  }

  override fun onResume() {
    super.onResume()
    refreshModelControls()
    storage.postDelayed(checkWhileOpen, 1000)
  }

  override fun onPause() {
    storage.removeCallbacks(checkWhileOpen)
    super.onPause()
  }

  private fun refreshModelControls() {
    modelsPresent = ModelFiles.present(session.models)
    val message = if (modelsPresent) "Model on this phone · 6.5 GB including packed weights"
      else "Allow 6.5 GB for model files and packed weights before downloading."
    if (storage.text != message) {
      storage.text = message
      download.text = if (modelsPresent) "Verify or repair model" else "Download model"
    }
    updateActions(session.state.value?.busy == true)
  }

  private fun updateActions(busy: Boolean) {
    actions.forEach { it.isEnabled = !busy && (it === download || modelsPresent) }
  }

  override fun onDestroy() { status.removeCallbacks(tick); super.onDestroy() }
  override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); setIntent(intent); autorun(intent) }

  private fun autorun(intent: Intent) {
    val extra = intent.getStringExtra("run") ?: return
    intent.removeExtra("run")
    try {
      val input = if (extra.startsWith("example:")) PageInput.Example(extra.removePrefix("example:"))
      else {
        val dir = File(filesDir, "inputs").canonicalFile
        val name = extra.removePrefix("photo:")
        val file = (if (File(name).isAbsolute) File(name) else File(dir, name)).canonicalFile
        require(file.parentFile == dir && file.isFile) { "Autorun input must be a file in files/inputs." }
        PageInput.Local(file)
      }
      session.parse(input)
    } catch (e: Exception) { status.text = e.message }
  }

  private fun drawPage(page: PageResult?) {
    drawn = page
    output.removeAllViews()
    // A screenful of room under a page, so it can scroll to the top while its list is still short.
    output.minimumHeight = if (page == null) 0 else scroll.height
    if (page == null) return
    // A new page: bring it to the top of the screen, so its blocks are seen as they arrive.
    if (page.blocks.isEmpty()) output.post { scroll.scrollTo(0, status.top) }
    val entries = mutableListOf<ReadingBlockView>()
    lateinit var overlay: PageOverlay
    fun select(index: Int) {
      overlay.selected = index
      entries.forEachIndexed { i, text ->
        text.setBackgroundColor(if (i == index) 0xffe0efef.toInt() else Color.TRANSPARENT)
        text.isSelected = i == index
      }
      val entry = entries[index]
      val area = android.graphics.Rect()
      entry.getDrawingRect(area)
      scroll.offsetDescendantRectToMyCoords(entry, area)
      scroll.smoothScrollTo(0, area.top - dp(8))
      entry.announceForAccessibility(page.blocks[index].label)
    }
    overlay = PageOverlay(this, page, ::select)
    output.addView(overlay, LinearLayout.LayoutParams(-1, -2))
    if (page.blocks.isEmpty()) return
    output.addView(label("Reading order", 19, true))
    output.addView(label("Tap a block to mark its box or copy its source.", 13))
    page.blocks.forEachIndexed { i, block ->
      val entry = ReadingBlockView(this, block, overlay.color(block.label)).apply {
        setOnClickListener { select(i) }
      }
      entries.add(entry)
      output.addView(entry)
    }
  }

  private fun showStatus(view: ScreenState) {
    status.text = if (view.start == 0L) view.message else {
      val end = if (view.busy) SystemClock.elapsedRealtime() else view.finished
      val tokens = if (view.tokens > 0) " · ${view.tokens} tokens" else ""
      "${view.message}$tokens · ${(end - view.start) / 1000} s"
    }
  }

  private fun row() = LinearLayout(this).also { column.addView(it) }
  private fun dp(n: Int) = (n * resources.displayMetrics.density + 0.5f).toInt()
  private fun label(value: String, size: Int, bold: Boolean = false) = TextView(this).apply {
    text = value
    textSize = size.toFloat()
    if (bold) setTypeface(typeface, Typeface.BOLD)
    setPadding(0, dp(5), 0, dp(5))
  }
  private fun button(parent: LinearLayout, title: String, action: () -> Unit) = Button(this).also {
    it.text = title
    it.isAllCaps = false
    it.setOnClickListener { action() }
    parent.addView(it)
    actions.add(it)
  }
}
