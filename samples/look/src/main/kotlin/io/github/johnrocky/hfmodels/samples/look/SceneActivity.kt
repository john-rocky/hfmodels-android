package io.github.johnrocky.hfmodels.samples.look

import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import io.github.johnrocky.hfmodels.BackendKind
import io.github.johnrocky.hfmodels.BackendPolicy
import io.github.johnrocky.hfmodels.HfModels
import io.github.johnrocky.hfmodels.NetworkPolicy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.util.Locale

/**
 * One photo, one line of text, one answer, on a dark full-screen layout made to be filmed.
 *
 * Two kinds, chosen with `--es kind`:
 * - `find` (default): the line names what to look for ("keys", or what it is for: "where do I throw this bottle");
 *   the app sends the model cards' detection prompt ([Boxes.prompt]) and draws the boxes: the rest of the photo
 *   dims and each box flies onto its object, with "Found in <s> s" under the photo.
 * - `ask`: the line is a question; the answer streams into a large card under the photo.
 *
 * The photo fills the screen; a tap on it opens the system photo picker. The top line names the model and says
 * "Offline" while the phone is in airplane mode. While the model works, the line under the photo counts the seconds.
 * Opened from the launcher (the "Find" icon, no extras) it starts on a bundled photo with LFM2.5-VL-450M; a tap on
 * the model name picks another LFM2.5-VL model, and the first load of each downloads it from the Hub.
 * `--es footer <text>` adds one small line under the input; `--es endline <text>` replaces it, larger, once a find
 * has settled. `--es device <name>` names the phone in the top line.
 *
 *     # APP_ID is the installed package name.
 *     adb shell am start -n $APP_ID/io.github.johnrocky.hfmodels.samples.look.SceneActivity \
 *         --es model lfm2.5-vl-450m --es kind find --es photo scenes/keys.jpg --es hint "What are you looking for?" \
 *         --es query keys --ez autoplay true --ei delay 3 --ei typing 90 --es backend gpu
 *
 * With `autoplay` the app waits `delay` seconds after the model is ready, types `query` one character every `typing`
 * ms into the line (the keyboard stays hidden) and sends it, as a finger would. Every answer is written to
 * getExternalFilesDir(null)/scene-result-<epoch s>.json (the raw answer, the boxes, the times, the backend, the photo's
 * sha256); logcat tag `scene`: READY and DONE lines.
 */
class SceneActivity : ComponentActivity() {
    private companion object { const val TAG = "scene" }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var looker: Looker
    private lateinit var lookModel: LookModel
    private lateinit var spotlight: SpotlightView
    private lateinit var input: EditText
    private lateinit var send: TextView
    private lateinit var top: TextView
    private lateinit var offline: TextView
    private lateinit var result: TextView
    private var kind = "find"
    private var picture: Picture? = null
    private var photoName = ""
    private var job: Job? = null
    private var ready = false

    private val pickPhoto = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri: Uri? ->
        if (uri != null) loadPhoto(uri.lastPathSegment ?: "picked") { PhotoImport.load(contentResolver, uri) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        getExternalFilesDir(null)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setShowWhenLocked(true)
        kind = if (intent.getStringExtra("kind") == "ask") "ask" else "find"
        lookModel = LookModels.byId(intent.getStringExtra("model") ?: "lfm2.5-vl-450m")
        val descriptor = assets.open(lookModel.descriptorAsset).bufferedReader().use { it.readText() }
        val variant = intent.getStringExtra("variant") ?: lookModel.variant ?: Variants.forMemory(Long.MAX_VALUE)
        looker = Looker(HfModels(applicationContext), descriptor, variant, revision = lookModel.revision, repo = lookModel.repo)
        looker.policy = when (val b = intent.getStringExtra("backend") ?: "auto") {
            "auto" -> BackendPolicy.Auto
            "gpu" -> BackendPolicy.Require(BackendKind.GPU)
            "cpu" -> BackendPolicy.Require(BackendKind.CPU)
            else -> BackendPolicy.RequireProfile(b)
        }
        looker.network = if (intent.getStringExtra("network") == "offline") NetworkPolicy.Offline else null
        setContentView(layout(intent.getStringExtra("hint") ?: if (kind == "find") "What do you need?" else "Ask about this photo"))
        // Opened from the launcher ("Find" icon): a bundled photo to start from; a tap on it picks your own.
        val standalone = intent.getStringExtra("photo") == null && intent.getStringExtra("model") == null

        val photo = intent.getStringExtra("photo") ?: if (standalone) "scenes/desk.jpg" else null
        // `--es crop x1,y1,x2,y2`: fractions of the photo to keep (a framing of a bundled photo), before the model sees it.
        val crop = intent.getStringExtra("crop")?.split(',')?.mapNotNull { it.trim().toFloatOrNull() }?.takeIf { it.size == 4 }
        if (photo != null) loadPhoto(photo.substringAfterLast('/'), display = {
            // The screen draws the bundled photo at its own size (sharp when zoomed); the model gets the scaled bytes.
            val full = assets.open(photo).use { BitmapFactory.decodeStream(it) }
            if (crop == null) full else cropBitmap(full, crop)
        }) {
            val p = PhotoImport.loadAsset(assets, photo)
            if (crop == null) p else cropped(p, crop)
        }
        scope.launch { prepare() }
    }

    override fun onResume() {
        super.onResume()
        offline.visibility = if (airplane()) View.VISIBLE else View.GONE
    }

    override fun onDestroy() {
        scope.cancel()
        looker.closeNow()
        super.onDestroy()
    }

    private fun airplane() = Settings.Global.getInt(contentResolver, Settings.Global.AIRPLANE_MODE_ON, 0) == 1

    private suspend fun prepare() {
        ready = false
        val name = lookModel.repo.substringAfter('/')
        top.text = "$name · getting ready…"
        looker.onEvent = { e ->
            when (e) {
                is io.github.johnrocky.hfmodels.LoadEvent.DownloadStarted -> top.text = "$name · downloading ${mb(e.totalBytes)} (first run)"
                is io.github.johnrocky.hfmodels.LoadEvent.Downloading -> top.text = "$name · downloading ${mb(e.bytes)} / ${mb(e.totalBytes)}"
                is io.github.johnrocky.hfmodels.LoadEvent.Verifying -> top.text = "$name · checking the file…"
                else -> {}
            }
        }
        try {
            looker.prepare()
        } catch (t: Throwable) {
            top.text = Looker.describe(t); Log.e(TAG, "FAILED ${Looker.describe(t)}"); return
        }
        ready = true
        val i = looker.model?.info
        // `--es device <name>`: name the phone in the top line ("on a Pixel 8a") instead of "on this phone".
        top.text = "${lookModel.repo.substringAfter('/')} · " + (intent.getStringExtra("device")?.let { "on a $it" } ?: "on this phone")
        Log.i(TAG, "READY model=${lookModel.id} profile=${i?.profileId} load_ms=${looker.loadMs} open_ms=${looker.openMs} " +
            "commit=${i?.commit?.take(8)} runtime=${i?.runtimeVersion} components=${i?.components?.entries?.joinToString(",") { "${it.key}=${it.value.initialized}" }} airplane=${airplane()}")
        if (intent.getBooleanExtra("autoplay", false)) autoplay()
    }

    private fun autoplay() {
        intent.removeExtra("autoplay")
        val query = intent.getStringExtra("query") ?: return
        val delayS = intent.getIntExtra("delay", 3)
        val typing = intent.getIntExtra("typing", 90).toLong()
        scope.launch {
            delay(delayS * 1000L)
            input.setText("")
            for (c in query) { input.append(c.toString()); delay(typing) }
            delay(500)
            onSend()
        }
    }

    private var footerView: TextView? = null

    private fun loadPhoto(name: String, display: (() -> android.graphics.Bitmap)? = null, load: () -> Photo) {
        scope.launch {
            val (p, shown) = try {
                withContext(Dispatchers.IO) { load().let { it to (display?.invoke() ?: BitmapFactory.decodeByteArray(it.bytes, 0, it.bytes.size)) } }
            } catch (t: Throwable) {
                top.text = "Could not read the photo: ${t.message}"; return@launch
            }
            picture = Picture(p.bytes)
            photoName = name
            spotlight.setPhoto(shown)
            result.visibility = View.GONE
            // Opened from the launcher: say once how to use your own photo.
            if (intent.getStringExtra("photo") == null && intent.getStringExtra("model") == null && name == "desk.jpg") {
                result.text = "Tap the photo to use your own"; result.textSize = 16f; result.visibility = View.VISIBLE
            }
            // A new photo needs a new conversation on a model that has held none (Looker's rule).
            if (looker.heldConversation) { ready = false; scope.launch { prepare() } }
        }
    }

    private fun onSend() {
        val text = input.text.toString().trim()
        val pic = picture ?: return
        if (text.isEmpty() || job?.isActive == true) return
        (getSystemService(InputMethodManager::class.java)).hideSoftInputFromWindow(input.windowToken, 0)
        val prompt = if (kind == "find") Boxes.prompt(text) else text
        spotlight.clearBoxes()
        result.visibility = View.GONE
        result.textSize = if (kind == "find") 26f else 22f
        send.alpha = 0.4f
        job = scope.launch {
            spotlight.scan(true)
            val t0 = SystemClock.elapsedRealtimeNanos()
            // While the model works, a live clock on the app's own time, so the wait reads as work and not as a freeze.
            val ticker = if (kind == "find") scope.launch {
                result.visibility = View.VISIBLE
                while (true) {
                    result.text = "Looking… " + secs((SystemClock.elapsedRealtimeNanos() - t0) / 1e6)
                    delay(100)
                }
            } else null
            if (kind == "ask") { result.text = ""; result.visibility = View.VISIBLE }
            try {
                // A further question about the same photo would be a text-only turn; a scene asks once per photo.
                if (looker.heldConversation) looker.prepare()
                val reply = looker.ask(pic, prompt) { piece, _ ->
                    if (kind == "ask") runOnUiThread { result.append(piece) }
                }
                val ms = (SystemClock.elapsedRealtimeNanos() - t0) / 1e6
                ticker?.cancel()
                spotlight.scan(false)
                val boxes = if (kind == "find") Boxes.parse(reply.text) else emptyList()
                if (kind == "find") {
                    spotlight.reveal(boxes)
                    result.text = if (boxes.isEmpty()) "Not found · ${secs(ms)}" else "Found · ${secs(ms)} on the phone"
                    result.visibility = View.VISIBLE
                    // `--es endline <text>`: once the find has settled, the line under the input grows into it.
                    val end = intent.getStringExtra("endline")?.replace("\\n", "\n")
                    val f = footerView
                    if (end != null && f != null && boxes.isNotEmpty()) scope.launch {
                        delay(1700)
                        f.animate().alpha(0f).setDuration(150).withEndAction {
                            f.text = end; f.textSize = 19f; f.setTypeface(f.typeface, android.graphics.Typeface.BOLD)
                            f.setTextColor(Color.WHITE); f.animate().alpha(1f).setDuration(250).start()
                        }.start()
                    }
                }
                record(text, prompt, reply, boxes, ms)
            } catch (t: Throwable) {
                ticker?.cancel()
                spotlight.scan(false)
                result.text = Looker.describe(t); result.visibility = View.VISIBLE
                Log.e(TAG, "FAILED ${Looker.describe(t)}")
            } finally {
                send.alpha = 1f
            }
        }
    }

    private fun record(query: String, prompt: String, reply: Reply, boxes: List<Box>, ms: Double) {
        val i = looker.model?.info
        val epoch = System.currentTimeMillis() / 1000
        val sha = MessageDigest.getInstance("SHA-256").digest(picture!!.bytes).joinToString("") { "%02x".format(it) }
        val o = JSONObject()
            .put("model", "${lookModel.repo}@${i?.commit}").put("variant", i?.variantId).put("profile", i?.profileId)
            .put("runtime", i?.runtimeVersion)
            .put("components", JSONObject().apply { i?.components?.forEach { (k, v) -> put(k, v.initialized?.name) } })
            .put("kind", kind).put("photo", photoName).put("photo_jpeg_sha256", sha).put("query", query).put("prompt", prompt)
            .put("answer", reply.text).put("send_to_answer_ms", ms).put("first_token_ms", reply.timing.firstTokenMs)
            .put("chunks", reply.timing.chunks).put("load_ms", reply.loadMs).put("open_ms", reply.openMs)
            .put("airplane_mode", airplane())
            .put("boxes", JSONArray().apply { boxes.forEach { put(JSONObject().put("label", it.label).put("bbox", JSONArray(listOf(it.x1, it.y1, it.x2, it.y2)))) } })
        File(getExternalFilesDir(null), "scene-result-$epoch.json").writeText(o.toString(1))
        Log.i(TAG, "DONE ${o}")
    }

    private fun cropBitmap(src: android.graphics.Bitmap, c: List<Float>): android.graphics.Bitmap {
        val x = (c[0] * src.width).toInt().coerceIn(0, src.width - 1)
        val y = (c[1] * src.height).toInt().coerceIn(0, src.height - 1)
        val w = ((c[2] - c[0]) * src.width).toInt().coerceIn(1, src.width - x)
        val h = ((c[3] - c[1]) * src.height).toInt().coerceIn(1, src.height - y)
        return android.graphics.Bitmap.createBitmap(src, x, y, w, h)
    }

    private fun cropped(p: Photo, c: List<Float>): Photo {
        val out = cropBitmap(BitmapFactory.decodeByteArray(p.bytes, 0, p.bytes.size), c)
        val w = out.width; val h = out.height
        val bytes = java.io.ByteArrayOutputStream().also { out.compress(android.graphics.Bitmap.CompressFormat.JPEG, PhotoImport.QUALITY, it) }.toByteArray()
        return Photo(bytes, w, h, p.sourceWidth, p.sourceHeight)
    }

    private fun mb(bytes: Long): String = if (bytes <= 0) "?" else String.format(Locale.US, "%.0f MB", bytes / 1e6)

    private fun secs(ms: Double) = String.format(Locale.US, "%.1f s", ms / 1000.0)

    private fun dp(v: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, resources.displayMetrics)

    private fun layout(hint: String): View {
        val root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        spotlight = SpotlightView(this).apply { setOnClickListener {
            if (job?.isActive != true) pickPhoto.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        } }
        val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(20f).toInt(), dp(44f).toInt(), dp(20f).toInt(), dp(12f).toInt())
        }
        top = TextView(this).apply {
            // The model's name is what changes from one find to the next: large enough to read in a feed.
            setTextColor(Color.WHITE); typeface = Typeface.DEFAULT_BOLD; maxLines = 1; gravity = Gravity.CENTER_VERTICAL
            // One line: up to 21 sp, smaller when the model and device name would wrap beside the chip.
            androidx.core.widget.TextViewCompat.setAutoSizeTextTypeUniformWithConfiguration(
                this, 12, 21, 1, android.util.TypedValue.COMPLEX_UNIT_SP)
            // A tap on the model name picks another model (the screen starts again with it).
            setOnClickListener { v ->
                if (job?.isActive == true) return@setOnClickListener
                val menu = android.widget.PopupMenu(this@SceneActivity, v)
                val choices = LookModels.ALL.filter { it.id.startsWith("lfm2.5-vl") }
                choices.forEachIndexed { i, m -> menu.menu.add(0, i, i, m.repo.substringAfter('/')) }
                menu.setOnMenuItemClickListener { item ->
                    val next = android.content.Intent(intent).putExtra("model", choices[item.itemId].id)
                    if (intent.getStringExtra("photo") == null) next.putExtra("photo", "scenes/desk.jpg")
                    finish(); startActivity(next); true
                }
                menu.show()
            }
        }
        offline = TextView(this).apply {
            text = "✈  Offline"; setTextColor(Color.BLACK); textSize = 14f; typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(12f).toInt(), dp(4f).toInt(), dp(12f).toInt(), dp(4f).toInt())
            background = GradientDrawable().apply { cornerRadius = dp(14f); setColor(Color.WHITE) }
        }
        bar.addView(top, LinearLayout.LayoutParams(0, dp(30f).toInt(), 1f)) // fixed height: auto-size needs one
        bar.addView(offline)
        column.addView(bar)
        column.addView(spotlight, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        result = TextView(this).apply {
            setTextColor(Color.WHITE); textSize = if (kind == "find") 26f else 22f; typeface = Typeface.DEFAULT_BOLD
            gravity = if (kind == "find") Gravity.CENTER else Gravity.START
            setPadding(dp(24f).toInt(), dp(16f).toInt(), dp(24f).toInt(), dp(8f).toInt())
            visibility = View.GONE
        }
        column.addView(result)
        val pill = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(22f).toInt(), dp(6f).toInt(), dp(6f).toInt(), dp(6f).toInt())
            background = GradientDrawable().apply { cornerRadius = dp(32f); setColor(Color.rgb(38, 38, 40)) }
        }
        input = EditText(this).apply {
            this.hint = hint; setHintTextColor(Color.argb(140, 255, 255, 255)); setTextColor(Color.WHITE); textSize = 22f
            background = null; isSingleLine = true; imeOptions = EditorInfo.IME_ACTION_SEND
            showSoftInputOnFocus = !intent.getBooleanExtra("autoplay", false)
            setOnEditorActionListener { _, id, _ -> if (id == EditorInfo.IME_ACTION_SEND) { onSend(); true } else false }
        }
        send = TextView(this).apply {
            text = "↑"; textSize = 26f; typeface = Typeface.DEFAULT_BOLD; setTextColor(Color.BLACK); gravity = Gravity.CENTER
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.rgb(255, 214, 10)) }
            setOnClickListener { onSend() }
        }
        pill.addView(input, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        pill.addView(send, LinearLayout.LayoutParams(dp(52f).toInt(), dp(52f).toInt()))
        column.addView(pill, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            setMargins(dp(16f).toInt(), dp(8f).toInt(), dp(16f).toInt(), dp(36f).toInt())
        })
        // `--ez zoom true`: after the box lands, move in on it (one box only).
        spotlight.zoomOnReveal = intent.getBooleanExtra("zoom", false)
        // `--es footer <text>`: one small line under the input (where to get the app), off by default.
        intent.getStringExtra("footer")?.let { f ->
            (column.getChildAt(column.childCount - 1).layoutParams as LinearLayout.LayoutParams).bottomMargin = dp(10f).toInt()
            footerView = TextView(this).apply {
                text = f; textSize = 14f; setTextColor(Color.argb(170, 255, 255, 255)); gravity = Gravity.CENTER
                setPadding(dp(12f).toInt(), 0, dp(12f).toInt(), dp(30f).toInt())
            }
            column.addView(footerView)
        }
        root.addView(column)
        return root
    }
}
