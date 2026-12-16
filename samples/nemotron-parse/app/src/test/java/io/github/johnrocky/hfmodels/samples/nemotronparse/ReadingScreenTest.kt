package io.github.johnrocky.hfmodels.samples.nemotronparse

import android.app.Activity
import android.content.ClipboardManager
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.view.children
import androidx.core.view.descendants
import androidx.lifecycle.ViewModelProvider
import java.io.File
import java.io.RandomAccessFile
import java.time.Duration
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ReadingScreenTest {
  private fun startScreen() = Robolectric.buildActivity(MainActivity::class.java).also { controller ->
    // Each Robolectric test has a new Application in the same JVM. Scope the real PageSession
    // to this Application instead of reusing AndroidX's process-wide default factory.
    val activity = controller.get()
    val factory = ViewModelProvider.AndroidViewModelFactory(activity.application)
    val session = ViewModelProvider(activity.viewModelStore, factory)[PageSession::class.java]
    check(session.models == File(activity.filesDir, "models"))
    controller.setup()
  }

  private fun root(activity: MainActivity) = activity.findViewById<ViewGroup>(android.R.id.content)
  private fun choose(activity: MainActivity) =
    root(activity).descendants.filterIsInstance<Button>().single { it.text == "Choose photo" }

  // Size-only UI readiness can be exercised with sparse placeholders; parsing still requires hashes.
  private fun stageFiles(activity: MainActivity): Pair<File, File> {
    val dir = File(activity.filesDir, "models")
    for (spec in ModelFiles.specs) {
      val file = File(dir, spec.path)
      file.parentFile!!.mkdirs()
      val pending = File(file.path + ".part")
      RandomAccessFile(pending, "rw").use { it.setLength(spec.bytes) }
      if (spec == ModelFiles.specs.last()) return pending to file
      check(pending.renameTo(file))
    }
    error("Empty model manifest")
  }

  @Test fun foregroundPushEnablesPickerAfterTheFinalRename() {
    val controller = startScreen()
    try {
      val activity = controller.get()
      val button = choose(activity)
      assertFalse(button.isEnabled)
      val (pending, final) = stageFiles(activity)
      val ui = shadowOf(Looper.getMainLooper())
      ui.idleFor(Duration.ofSeconds(1))
      assertFalse(button.isEnabled)
      check(pending.renameTo(final))
      ui.idleFor(Duration.ofSeconds(1))
      assertTrue(button.isEnabled)
    } finally { controller.pause().stop().destroy() }
  }

  @Test fun resumeAndPickerCancellationRefreshTheSameActivityImmediately() {
    val controller = startScreen()
    try {
      val activity = controller.get()
      val button = choose(activity)
      assertFalse(button.isEnabled)
      controller.pause().stop()
      val (pending, final) = stageFiles(activity)
      check(pending.renameTo(final))
      controller.restart().start().resume()
      assertTrue(button.isEnabled)
      button.performClick()
      val request = shadowOf(activity).nextStartedActivityForResult
      check(final.renameTo(pending))
      assertTrue(activity.activityResultRegistry.dispatchResult(request.requestCode, Activity.RESULT_CANCELED, null))
      assertFalse(button.isEnabled)
    } finally { controller.pause().stop().destroy() }
  }

  @Config(sdk = [34], qualifiers = "w360dp-h780dp-xxhdpi")
  @Test fun aPageMovesToTheTopAndItsTableIsOnScreen() {
    val blocks = Layout.blocks(pageFixture("table").getString("text"), PageGeometry(1664, 2048))
    val controller = startScreen()
    try {
      val activity = controller.get()
      val photo = Bitmap.createBitmap(1400, 1000, Bitmap.Config.ARGB_8888)
      val session = ViewModelProvider(activity)[PageSession::class.java]
      val ui = shadowOf(Looper.getMainLooper())
      ui.idleFor(Duration.ofSeconds(1))
      session.state.value = ScreenState("Reading", true, result = PageResult(photo, emptyList(), "photo"))
      ui.idleFor(Duration.ofSeconds(2))
      val scroll = root(activity).descendants.filterIsInstance<ScrollView>().single()
      assertTrue(scroll.keepScreenOn)
      fun top(view: View) = Rect().also { scroll.offsetDescendantRectToMyCoords(view, it) }.top - scroll.scrollY
      val page = root(activity).descendants.filterIsInstance<PageOverlay>().single()
      assertTrue("page top ${top(page)}", top(page) in 0..scroll.height / 10)
      session.state.value = ScreenState("Parsed 2 blocks", result = PageResult(photo, blocks, "photo"))
      ui.idleFor(Duration.ofSeconds(2))
      val table = root(activity).descendants.filterIsInstance<ReadingBlockView>().last()
      assertFalse(scroll.keepScreenOn)
      assertTrue("table ends at ${top(table) + table.height} of ${scroll.height}", top(table) + table.height <= scroll.height)
      val copy = table.descendants.filterIsInstance<Button>().single()
      assertEquals(View.GONE, copy.visibility)
      table.performClick()
      assertEquals(View.VISIBLE, copy.visibility)
    } finally { controller.pause().stop().destroy() }
  }

  @Test fun pickerHarborPageDisplaysCellsSelectsTheBlockAndCopiesExactSource() {
    // On a Galaxy S26, table.png chosen with the photo picker gave this fixture: the same 99 IDs and both blocks.
    val fixture = pageFixture("table")
    assertEquals(99, fixture.getJSONArray("ids").length())
    val blocks = Layout.blocks(fixture.getString("text"), PageGeometry(1664, 2048))
    val controller = startScreen()
    try {
      val activity = controller.get()
      val photo = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888)
      val session = ViewModelProvider(activity)[PageSession::class.java]
      session.state.value = ScreenState("Parsed 2 blocks", result = PageResult(photo, blocks, "photo"))
      val entries = root(activity).descendants.filterIsInstance<ReadingBlockView>().toList()
      assertEquals(2, entries.size)
      fun heading(entry: ReadingBlockView) =
        (entry.getChildAt(0) as LinearLayout).children.filterIsInstance<TextView>().first().text.toString()
      assertEquals(listOf("Section-header", "Table"), entries.map(::heading))
      assertEquals("Harbor survey", (entries.first().getChildAt(1) as TextView).text.toString())
      val table = entries.last()
      val rows = table.children.drop(1).map { row ->
        (row as LinearLayout).children.map { (it as TextView).text.toString() }.toList()
      }.toList()
      assertEquals(harborRows, rows)
      table.performClick()
      assertTrue(table.isSelected)
      assertEquals(1, root(activity).descendants.filterIsInstance<PageOverlay>().single().selected)
      table.descendants.filterIsInstance<Button>().single().performClick()
      val clipboard = checkNotNull(activity.getSystemService(ClipboardManager::class.java))
      val raw = fixture.getJSONArray("blocks").getJSONObject(1).getString("text")
      assertEquals(raw, clipboard.primaryClip!!.getItemAt(0).text.toString())
      assertEquals(raw, blocks.last().text)
    } finally { controller.pause().stop().destroy() }
  }
}
