package com.vanipy.bidik

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * A clip the one-pass decode can only read a frame or two out of - a very
 * short clip, or a decoder that gave up early. Fewer than three frames is not
 * enough to compare anything, so the search must not pretend it compared them:
 * it says in the export that the sequential pass failed and takes the seek
 * path instead.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MainActivityTrimTooFewFramesArmsTest {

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
        return File(dir, "short.mp4").apply { writeBytes(ByteArray(64)) }
    }

    private fun screen(): MainActivity =
        Robolectric.buildActivity(MainActivity::class.java).setup().get().apply {
            workDispatcher = kotlinx.coroutines.Dispatchers.Unconfined
            trimFrameSource = { FakeFrames() }
            seamGrid = { _, _ -> ByteArray(LoopAnalyzer.GRID_W * LoopAnalyzer.GRID_H) { 7 } }
            syncPoints = { LongArray(0) }
        }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    @Test
    fun aClipWithTooFewFramesTakesTheSeekPathAndSaysSo() {
        val activity = screen()
        // Two frames is below the three a comparison needs.
        activity.analysisGrids = { _, _, _ ->
            listOf(
                FrameDecoder.TimedGrid(0L, ByteArray(LoopAnalyzer.GRID_W * LoopAnalyzer.GRID_H)),
                FrameDecoder.TimedGrid(33L, ByteArray(LoopAnalyzer.GRID_W * LoopAnalyzer.GRID_H))
            )
        }

        activity.showTrimExport(recording())
        idle()

        assertTrue("a search that read two frames did not report the sequential pass as failed: ${DiagLog.fullText(app())}",
            DiagLog.fullText(app()).contains("sequential-failed"))
    }
}
