package io.github.johnrocky.modelshelf

import android.Manifest
import android.annotation.SuppressLint
import android.content.pm.PackageManager
import androidx.compose.runtime.mutableStateOf
import android.app.Application
import android.content.ComponentCallbacks2
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.FileProvider
import io.github.johnrocky.hfmodels.BackendKind
import io.github.johnrocky.hfmodels.BackendPolicy
import io.github.johnrocky.hfmodels.BundledCatalog
import java.io.ByteArrayOutputStream
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class Photo(val bitmap: Bitmap, val jpeg: ByteArray, val label: String)

class ShelfApplication : Application() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val catalog by lazy { BundledCatalog.load(this) }
    private var variants = emptyMap<Task, String>()
    private var backends = emptyMap<Task, BackendPolicy>()
    private val offerDelegate = lazy { catalogOffers(catalog, variants) }
    val offers by offerDelegate
    val models by lazy { ShelfModels(this, catalog, offers, backends) }

    fun configureDeviceCheck(intent: Intent) {
        if (offerDelegate.isInitialized()) return
        variants = mapOf(Task.Talk to "talk_variant", Task.Look to "variant")
            .mapNotNull { (task, extra) -> intent.getStringExtra(extra)?.let { task to it } }.toMap()
        backends = mapOf(Task.Talk to "talk_backend", Task.Look to "look_backend")
            .mapNotNull { (task, extra) -> intent.getStringExtra(extra)?.let { task to checkBackend(it) } }.toMap()
    }

    private val controllerDelegate = lazy { ShelfController(models, scope) }
    val controller by controllerDelegate
    private var photoJob: Job? = null
    val wall by lazy { readWall(readAsset("wall.json")) }

    fun readAsset(path: String) = assets.open(path).bufferedReader().use { it.readText() }

    @Suppress("DEPRECATION")
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND && controllerDelegate.isInitialized()) controller.trim()
    }

    fun selectPhoto(source: ImageDecoder.Source, label: String, question: String, cleanup: () -> Unit = {}) {
        photoJob?.cancel()
        photoJob = scope.launch {
            try {
                val photo = withContext(Dispatchers.IO) {
                    val bitmap = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                        val size = info.size
                        val scale = minOf(1.0, 768.0 / maxOf(size.width, size.height))
                        decoder.setTargetSize((size.width * scale).toInt().coerceAtLeast(1),
                            (size.height * scale).toInt().coerceAtLeast(1))
                    }
                    val jpeg = ByteArrayOutputStream().use { out ->
                        check(bitmap.compress(Bitmap.CompressFormat.JPEG, 90, out))
                        out.toByteArray()
                    }
                    Photo(bitmap, jpeg, label)
                }
                controller.photo(photo, question)
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                controller.photoProblem()
            } finally {
                cleanup()
            }
        }
    }

    fun example(example: PhotoExample, question: String = example.question) =
        selectPhoto(ImageDecoder.createSource(assets, "examples/${example.file}"), example.label, question)
}

// This screen uses ComponentActivity without fragments.
@SuppressLint("InvalidFragmentVersionForActivityResult")
class MainActivity : ComponentActivity() {
    private val shelf get() = application as ShelfApplication
    private var cameraFile: File? = null

    internal var checkInput: AudioSource? = null
    private val denied = mutableStateOf(false)
    private var pendingStart = false
    private var resumed = false

    private val microphone = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        denied.value = !granted
        pendingStart = granted
        startIfReady()
    }

    private fun startIfReady() {
        if (!resumed || !pendingStart) return
        pendingStart = false
        val controller = shelf.controller
        if (controller.page.value == Page.Listen && controller.storage(Task.Listen).value.onPhone &&
            controller.sheet.value == null) {
            controller.listening.start(checkInput ?: Microphone)
        }
    }

    private fun hasMicrophonePermission() =
        checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    private fun startListening() {
        if (checkInput == null && !hasMicrophonePermission()) {
            microphone.launch(Manifest.permission.RECORD_AUDIO)
        } else {
            pendingStart = true
            startIfReady()
        }
    }

    override fun onResume() {
        super.onResume()
        resumed = true
        if (hasMicrophonePermission()) denied.value = false
        startIfReady()
    }

    override fun onPause() {
        resumed = false
        pendingStart = false
        shelf.controller.listening.cancel()
        shelf.controller.speaking.stop()
        super.onPause()
    }

    private val pick = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        uri?.let(::importPhoto)
    }
    private val take = registerForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val file = cameraFile
        cameraFile = null
        if (ok && file != null) shelf.selectPhoto(ImageDecoder.createSource(file), "Camera photo", "", { file.delete() })
        else file?.delete()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        cameraFile = savedInstanceState?.getString("cameraFile")?.let(::File)
        configureDeviceCheck(intent)
        enableEdgeToEdge()
        setContent { ShelfApp(shelf, ::pickPhoto, ::takePhoto, ::startListening, denied.value) }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        configureDeviceCheck(intent)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("cameraFile", cameraFile?.path)
        super.onSaveInstanceState(outState)
    }

    private fun configureDeviceCheck(intent: Intent) {
        if (!BuildConfig.DEBUG || !intent.getBooleanExtra("deviceCheck", false)) return
        setShowWhenLocked(true)
        setTurnScreenOn(true)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        shelf.configureDeviceCheck(intent)
    }

    private fun importPhoto(uri: Uri) =
        shelf.selectPhoto(ImageDecoder.createSource(contentResolver, uri), "Picked photo", "")

    private fun pickPhoto() {
        try {
            pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        } catch (_: android.content.ActivityNotFoundException) {
            shelf.controller.photoProblem()
        }
    }

    private fun takePhoto() {
        try {
            val dir = File(cacheDir, "camera").apply { mkdirs() }
            val file = File.createTempFile("photo-", ".jpg", dir)
            cameraFile = file
            take.launch(FileProvider.getUriForFile(this, "$packageName.photos", file))
        } catch (_: Exception) {
            cameraFile?.delete()
            cameraFile = null
            shelf.controller.photoProblem()
        }
    }
}


internal fun checkBackend(value: String): BackendPolicy = when (value) {
    "cpu" -> BackendPolicy.Require(BackendKind.CPU)
    "gpu" -> BackendPolicy.Require(BackendKind.GPU)
    "auto" -> BackendPolicy.Auto
    else -> error("Unknown backend: $value")
}
