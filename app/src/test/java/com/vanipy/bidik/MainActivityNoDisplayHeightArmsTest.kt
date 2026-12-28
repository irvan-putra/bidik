package com.vanipy.bidik

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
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
 * A display that reports no height at all. The search cuts the hidden system
 * bars out of the frame it compares, and the share is a fraction of the
 * display's height, so a height of nothing would be a division by zero: the
 * screen has to leave that cut at zero and still finish the search, on the
 * one-pass path and on the seek path alike.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MainActivityNoDisplayHeightArmsTest {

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
        return File(dir, "flat.mp4").apply { writeBytes(ByteArray(64)) }
    }

    private fun loopingGrids(): List<FrameDecoder.TimedGrid> =
        (0 until 60).map { i ->
            val phase = i % 30
            FrameDecoder.TimedGrid(
                (i * 33L),
                ByteArray(LoopAnalyzer.GRID_W * LoopAnalyzer.GRID_H) { (phase * 8).toByte() }
            )
        }

    /** A screen whose display reports no height, with the bars hidden. */
    private fun screen(): MainActivity =
        Robolectric.buildActivity(MainActivity::class.java).setup().get().apply {
            workDispatcher = kotlinx.coroutines.Dispatchers.Unconfined
            trimFrameSource = { FakeFrames() }
            seamGrid = { _, _ -> ByteArray(LoopAnalyzer.GRID_W * LoopAnalyzer.GRID_H) { 7 } }
            syncPoints = { LongArray(0) }
            RecordOptions.setBarsHidden(this, true)
            resources.displayMetrics.heightPixels = 0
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

    private fun fields(): List<EditText> = all(content(), EditText::class.java)

    @Test
    fun theOnePassSearchFinishesWithNoDisplayHeight() {
        val activity = screen()
        activity.analysisGrids = { _, onProgress, _ ->
            onProgress(60, 60)
            loopingGrids()
        }

        activity.showTrimExport(recording())
        idle()

        assertTrue("the search never finished: ${texts()}",
            texts().none { it.contains("looking for loop points") })
        assertTrue("the frame fields were left empty: ${fields().map { it.text }}",
            fields().all { it.text.toString().toLongOrNull() != null })
    }

    @Test
    fun theSeekSearchFinishesWithNoDisplayHeight() {
        val activity = screen()
        activity.analysisGrids = { _, _, _ ->
            listOf(
                FrameDecoder.TimedGrid(0L, ByteArray(LoopAnalyzer.GRID_W * LoopAnalyzer.GRID_H)),
                FrameDecoder.TimedGrid(33L, ByteArray(LoopAnalyzer.GRID_W * LoopAnalyzer.GRID_H))
            )
        }

        activity.showTrimExport(recording())
        idle()

        assertTrue("the seek path was never taken: ${DiagLog.fullText(app())}",
            DiagLog.fullText(app()).contains("sequential-failed"))
    }
}
