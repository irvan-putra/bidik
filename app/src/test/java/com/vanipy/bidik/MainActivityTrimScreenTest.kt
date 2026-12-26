package com.vanipy.bidik

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowAlertDialog
import java.io.File

/**
 * The trim screen as he opens it: a dialog over the recording, a frame preview
 * and a strip fed from the clip, the loop search reporting what it is doing,
 * and the two export buttons and the frame fields that belong to it.
 *
 * A fake frame source stands in for the decoder, so the screen can run in a
 * JVM. What the exports write is a later test's business.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MainActivityTrimScreenTest {

    /** Frames that never change, so the search has something to read. */
    private class FakeFrames(private val frames: Int = 30) : FrameSource {
        var closed = false
        override fun durationMs(): Long = (frames * 1000L) / 30L
        override fun frameAt(timeUs: Long, maxWidthPx: Int): Bitmap {
            val bitmap = Bitmap.createBitmap(64, 36, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            canvas.drawColor(Color.DKGRAY)
            val mark = ((timeUs / 33_000L) % 64L).toInt()
            canvas.drawRect(mark.toFloat(), 0f, (mark + 8).toFloat(), 36f, android.graphics.Paint().apply {
                color = Color.WHITE
            })
            return bitmap
        }

        override fun close() {
            closed = true
        }
    }

    private fun recording(name: String = "take.mp4"): File {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val dir = File(app.filesDir, "recordings").apply { mkdirs() }
        return File(dir, name).apply { writeBytes(ByteArray(64)) }
    }

    private fun screen(): MainActivity =
        Robolectric.buildActivity(MainActivity::class.java).setup().get().apply {
            workDispatcher = kotlinx.coroutines.Dispatchers.Unconfined
        }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    private fun <T : View> find(root: View, type: Class<T>, label: String? = null): T? {
        if (type.isInstance(root) && (label == null || (root as TextView).text?.toString() == label)) {
            return type.cast(root)
        }
        if (root is ViewGroup) {
            for (i in 0 until root.childCount) {
                val found = find(root.getChildAt(i), type, label)
                if (found != null) return found
            }
        }
        return null
    }

    private fun content(): View = ShadowAlertDialog.getLatestAlertDialog()!!.window!!.decorView

    @Test
    fun theTrimScreenOpensOnTheRecordingWithAPreviewAndAStrip() {
        val activity = screen()
        activity.trimFrameSource = { FakeFrames() }

        activity.showTrimExport(recording("take.mp4"))
        idle()

        val dialog = ShadowAlertDialog.getLatestAlertDialog()
        assertNotNull("the trim screen did not open", dialog)
        assertEquals("trim take.mp4", shadowOf(dialog!!).title.toString())
        assertNotNull("the frame preview is missing",
            find(content(), android.widget.ImageView::class.java))
        assertNotNull("the trim strip is missing",
            find(content(), TrimTimelineView::class.java))
        assertNotNull("the start frame field is missing",
            find(content(), EditText::class.java, null))
        assertNotNull("the GIF export button is missing", find(content(), Button::class.java, "Export GIF"))
        assertNotNull("the MP4 export button is missing", find(content(), Button::class.java, "Export MP4"))
    }

    @Test
    fun theLoopSearchReportsWhatItIsDoing() {
        val activity = screen()
        activity.trimFrameSource = { FakeFrames() }

        activity.showTrimExport(recording("take.mp4"))
        var state = ""
        repeat(40) {
            idle()
            Thread.sleep(50)
            val text = find(content(), TextView::class.java, null)
            state = (text?.text ?: "").toString()
            if (state.isNotEmpty() && !state.contains("looking for loop points")) return@repeat
        }
        idle()

        val texts = mutableListOf<String>()
        fun collect(view: View) {
            if (view is TextView) texts.add(view.text.toString())
            if (view is ViewGroup) for (i in 0 until view.childCount) collect(view.getChildAt(i))
        }
        collect(content())
        assertTrue("the loop search never said anything: $texts",
            texts.any { it.isNotBlank() && !it.contains("looking for loop points") })
    }

    @Test
    fun closingTheTrimScreenReleasesItsDecoder() {
        val activity = screen()
        val frames = FakeFrames()
        activity.trimFrameSource = { frames }

        activity.showTrimExport(recording("take.mp4"))
        idle()
        ShadowAlertDialog.getLatestAlertDialog()!!.dismiss()
        idle()

        assertTrue("the frame source was left open after the screen closed", frames.closed)
    }
}
