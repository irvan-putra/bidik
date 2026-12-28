package com.vanipy.bidik

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.Button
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
import kotlin.random.Random

/**
 * Export pressed while the loop search is still out. The search must not write
 * its own answer over the line the export has already put up: what the person
 * is reading at that moment is the export's business, not the search's.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MainActivityExportStartedArmsTest {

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
        return File(dir, "noise.mp4").apply { writeBytes(ByteArray(64)) }
    }

    /** Sixty frames that never repeat, so there is no loop to find. */
    private fun noiseGrids(): List<FrameDecoder.TimedGrid> {
        val random = Random(7)
        return (0 until 60).map { i ->
            FrameDecoder.TimedGrid(
                (i * 33L),
                ByteArray(LoopAnalyzer.GRID_W * LoopAnalyzer.GRID_H) { random.nextInt(256).toByte() }
            )
        }
    }

    private fun screen(): MainActivity =
        Robolectric.buildActivity(MainActivity::class.java).setup().get().apply {
            workDispatcher = kotlinx.coroutines.Dispatchers.Unconfined
            trimFrameSource = { FakeFrames() }
            seamGrid = { _, _ -> ByteArray(LoopAnalyzer.GRID_W * LoopAnalyzer.GRID_H) { 7 } }
            syncPoints = { LongArray(0) }
        }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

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
    fun aSearchThatFinishesAfterExportIsPressedKeepsItsAnswerToItself() {
        val activity = screen()
        activity.analysisGrids = { _, onProgress, _ ->
            onProgress(60, 60)
            noiseGrids()
        }

        activity.showTrimExport(recording())
        // Export pressed before the search's own answer reaches the screen.
        val export = button("Export GIF") ?: button("Export")
        assertTrue("no export action on the trim screen: ${all(content(), Button::class.java).map { it.text }}",
            export != null)
        export!!.performClick()
        idle()

        val shown = texts().joinToString(" | ")
        assertFalse("the search wrote its answer over the export's line: $shown",
            shown.contains("no loop found"))
        assertTrue("the export never got its own line up: $shown",
            shown.contains("GIF export") || shown.contains("Building GIF"))
    }

    @Test
    fun aRecordingWithMotionCaptureSaysWhyTheLoopBroke() {
        val file = recording()
        // The sidecar the recorder leaves when motion capture was on.
        File(file.parentFile, file.nameWithoutExtension + ".motion.csv")
            .writeText("t,x,y\n0,1,2\n")
        val activity = screen()
        activity.analysisGrids = { _, onProgress, _ ->
            onProgress(60, 60)
            noiseGrids()
        }

        activity.showTrimExport(file)
        idle()

        val shown = texts().joinToString(" | ")
        assertTrue("a recording with motion capture did not say so: $shown",
            shown.contains("motion capture was on"))
    }
}
