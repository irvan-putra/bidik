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
import org.junit.Assert.assertFalse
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
 * A span whose first and last frames the decoder cannot read. There is no
 * comparison to make, so there is nothing to warn about either: the export
 * must go ahead without the wraparound question, rather than stop and ask
 * about a mismatch nobody measured.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MainActivitySeamUnreadableArmsTest {

    private class FakeFrames : FrameSource {
        override fun durationMs(): Long = 2_000L
        override fun frameAt(timeUs: Long, maxWidthPx: Int): Bitmap {
            val bitmap = Bitmap.createBitmap(64, 36, Bitmap.Config.ARGB_8888)
            Canvas(bitmap).drawColor(Color.DKGRAY)
            return bitmap
        }

        override fun close() {}
    }

    private fun app(): Application = ApplicationProvider.getApplicationContext()

    private fun recording(): File {
        val dir = File(app().filesDir, "recordings").apply { mkdirs() }
        return File(dir, "unreadable.mp4").apply { writeBytes(ByteArray(64)) }
    }

    private fun loopingGrids(): List<FrameDecoder.TimedGrid> =
        (0 until 60).map { i ->
            val phase = i % 30
            FrameDecoder.TimedGrid(
                (i * 33L),
                ByteArray(LoopAnalyzer.GRID_W * LoopAnalyzer.GRID_H) { (phase * 8).toByte() }
            )
        }

    private fun screen(): MainActivity =
        Robolectric.buildActivity(MainActivity::class.java).setup().get().apply {
            workDispatcher = kotlinx.coroutines.Dispatchers.Unconfined
            trimFrameSource = { FakeFrames() }
            syncPoints = { LongArray(0) }
            seamGrid = { _, _ -> null }
        }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    /** The export runs on a background thread; drain until its line lands. */
    private fun drain() {
        repeat(200) {
            idle()
            if (texts().any { it.contains("GIF export") || it.contains("Building GIF") }) return
            Thread.sleep(5)
        }
    }

    private fun content(): View = ShadowAlertDialog.getLatestAlertDialog()!!.window!!.decorView

    private fun <T : View> all(root: View, type: Class<T>): List<T> {
        val out = mutableListOf<T>()
        fun walk(v: View) {
            if (type.isInstance(v)) out.add(type.cast(v))
            if (v is ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i))
        }
        walk(root)
        return out
    }

    private fun texts(): List<String> = all(content(), TextView::class.java).map { it.text.toString() }

    private fun button(label: String): Button? =
        all(content(), Button::class.java).firstOrNull { it.text.toString() == label }

    @Test
    fun aSpanTheDecoderCannotReadExportsWithoutTheWraparoundQuestion() {
        val activity = screen()
        activity.analysisGrids = { _, onProgress, _ ->
            onProgress(60, 60)
            loopingGrids()
        }

        activity.showTrimExport(recording())
        idle()
        val export = button("Export GIF")
        assertTrue("no Export GIF action: ${all(content(), Button::class.java).map { it.text }}",
            export != null)
        export!!.performClick()
        drain()

        val shown = texts().joinToString(" | ")
        assertFalse("the wraparound question was asked about a span nobody measured: $shown",
            shown.contains("does not loop"))
        assertTrue("the export never started: $shown",
            shown.contains("GIF export") || shown.contains("Building GIF"))
    }

    @Test
    fun aSpanWhoseLastFrameCannotBeReadExportsWithoutTheWraparoundQuestion() {
        val activity = screen()
        // The first frame reads, the last one does not: the comparison still
        // cannot be made, so the question still must not be asked.
        var calls = 0
        activity.seamGrid = { _, _ ->
            if (calls++ == 0) ByteArray(LoopAnalyzer.GRID_W * LoopAnalyzer.GRID_H) { 7 } else null
        }
        activity.analysisGrids = { _, onProgress, _ ->
            onProgress(60, 60)
            loopingGrids()
        }

        activity.showTrimExport(recording())
        idle()
        val export = button("Export GIF")
        assertTrue("no Export GIF action: ${all(content(), Button::class.java).map { it.text }}",
            export != null)
        export!!.performClick()
        drain()

        val shown = texts().joinToString(" | ")
        assertFalse("the wraparound question was asked with one frame unreadable: $shown",
            shown.contains("does not loop"))
        assertTrue("the export never started: $shown",
            shown.contains("GIF export") || shown.contains("Building GIF"))
    }
}
