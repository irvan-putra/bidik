package com.vanipy.bidik

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.Looper
import android.view.View
import android.view.ViewGroup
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
 * A clip short enough that the search read every frame it expected and more.
 * Nothing was cut short, so the answer must not carry the time-limit wording
 * that tells a person the search gave up before the end.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MainActivityStoppedEarlyArmsTest {

    private class ShortFrames : FrameSource {
        override fun durationMs(): Long = 500L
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
            trimFrameSource = { ShortFrames() }
            seamGrid = { _, _ -> ByteArray(LoopAnalyzer.GRID_W * LoopAnalyzer.GRID_H) { 7 } }
            syncPoints = { LongArray(0) }
        }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    private fun content(): View {
        val dialogs = ShadowAlertDialog.getShownDialogs().filter { it.isShowing }
        val trim = dialogs.lastOrNull {
            shadowOf(it).title?.toString()?.startsWith("trim ") == true
        } ?: dialogs.last()
        return trim.window!!.decorView
    }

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

    @Test
    fun aSearchThatReadEveryFrameItExpectedIsNotCalledStoppedEarly() {
        val activity = screen()
        activity.analysisGrids = { _, onProgress, _ ->
            onProgress(60, 60)
            loopingGrids()
        }

        activity.showTrimExport(recording())
        repeat(200) {
            idle()
            if (texts().any { it.contains("loop points found") || it.contains("no loop found") }) return@repeat
            Thread.sleep(5)
        }

        val shown = texts().joinToString(" | ")
        assertTrue("the search never answered: $shown", shown.contains("loop points found"))
        assertFalse("a search that read every frame said it stopped early: $shown",
            shown.contains("time limit"))
    }
}
