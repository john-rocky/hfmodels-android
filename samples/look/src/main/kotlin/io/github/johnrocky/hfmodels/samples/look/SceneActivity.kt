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
 * "Offline" while the phone is in airplane mode. Nothing else is on the screen.
 *
 *     adb shell am start -n io.github.johnrocky.hfmodels.samples.look/.SceneActivity \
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
        setContentView(layout(intent.getStringExtra("hint") ?: if (kind == "find") "What are you looking for?" else "Ask about this photo"))

        val photo = intent.getStringExtra("photo")
        if (photo != null) loadPhoto(photo.substringAfterLast('/')) { PhotoImport.loadAsset(assets, photo) }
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
        top.text = "${lookModel.repo.substringAfter('/')} · getting ready…"
        try {
            looker.prepare()
        } catch (t: Throwable) {
            top.text = Looker.describe(t); Log.e(TAG, "FAILED ${Looker.describe(t)}"); return
        }
        ready = true
        val i = looker.model?.info
        top.text = "${lookModel.repo.substringAfter('/')} · on this phone"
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

    private fun loadPhoto(name: String, load: () -> Photo) {
        scope.launch {
            val p = try { withContext(Dispatchers.IO) { load() } } catch (t: Throwable) {
                top.text = "Could not read the photo: ${t.message}"; return@launch
            }
            picture = Picture(p.bytes)
            photoName = name
            spotlight.setPhoto(BitmapFactory.decodeByteArray(p.bytes, 0, p.bytes.size))
            result.visibility = View.GONE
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
        send.alpha = 0.4f
        job = scope.launch {
            spotlight.scan(true)
            if (kind == "ask") { result.text = ""; result.visibility = View.VISIBLE }
            val t0 = SystemClock.elapsedRealtimeNanos()
            try {
                // A further question about the same photo would be a text-only turn; a scene asks once per photo.
                if (looker.heldConversation) looker.prepare()
                val reply = looker.ask(pic, prompt) { piece, _ ->
                    if (kind == "ask") runOnUiThread { result.append(piece) }
                }
                val ms = (SystemClock.elapsedRealtimeNanos() - t0) / 1e6
                spotlight.scan(false)
                val boxes = if (kind == "find") Boxes.parse(reply.text) else emptyList()
                if (kind == "find") {
                    spotlight.reveal(boxes)
                    result.text = if (boxes.isEmpty()) "Not found · ${secs(ms)}" else "Found in ${secs(ms)}"
                    result.visibility = View.VISIBLE
                }
                record(text, prompt, reply, boxes, ms)
            } catch (t: Throwable) {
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
        top = TextView(this).apply { setTextColor(Color.argb(200, 255, 255, 255)); textSize = 15f }
        offline = TextView(this).apply {
            text = "✈  Offline"; setTextColor(Color.BLACK); textSize = 14f; typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(12f).toInt(), dp(4f).toInt(), dp(12f).toInt(), dp(4f).toInt())
            background = GradientDrawable().apply { cornerRadius = dp(14f); setColor(Color.WHITE) }
        }
        bar.addView(top, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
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
        root.addView(column)
        return root
    }
}
