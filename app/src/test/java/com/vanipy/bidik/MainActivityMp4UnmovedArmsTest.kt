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
 * A cut whose video never reaches the file it was cut into - the copy left
 * nothing to move. The screen has to say the export failed rather than report
 * a saved video that is not there, and it has to clean up after itself.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MainActivityMp4UnmovedArmsTest {

    private class FakeFrames : FrameSource {
        override fun durationMs(): Long = 20_000L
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
        return File(dir, "take.mp4").apply { writeBytes(ByteArray(64)) }
    }

    private fun screen(): MainActivity =
        Robolectric.buildActivity(MainActivity::class.java).setup().get().apply {
            workDispatcher = kotlinx.coroutines.Dispatchers.Unconfined
            trimFrameSource = { FakeFrames() }
            seamGrid = { _, _ -> ByteArray(LoopAnalyzer.GRID_W * LoopAnalyzer.GRID_H) { 7 } }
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

    private fun button(label: String): Button =
        all(content(), Button::class.java).first { it.text.toString() == label }

    private fun openTrim(activity: MainActivity) {
        activity.showTrimExport(recording())
        idle()
        repeat(40) {
            val busy = texts().any {
                it.contains("looking for loop points") || it.startsWith("loop search:")
            }
            if (!busy) return@repeat
            Thread.sleep(50)
            idle()
        }
    }

    private fun setSpan(start: String, end: String) {
        val fields = all(content(), EditText::class.java)
        fields[0].setText(start)
        fields[1].setText(end)
    }

    private fun awaitUntil(message: String, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 5_000
        while (System.currentTimeMillis() < deadline) {
            idle()
            if (condition()) return
            Thread.sleep(5)
        }
        assertTrue(message, condition())
    }

    @Test
    fun aCutThatNeverReachesItsFileIsReportedAsFailed() {
        val activity = screen()
        // The copy wrote nothing: there is no partial file to move into place.
        activity.trimMp4 = { _, _, _, _, _, _ ->
            Mp4Trimmer.Result(
                actualStartMs = 0L, durationMs = 10_000L,
                videoSamples = 300, audioSamples = 0
            )
        }
        openTrim(activity)
        setSpan("0", "300")

        button("Export MP4").performClick()

        awaitUntil("an MP4 that never reached its file was not reported: ${texts()}") {
            texts().any { it.contains("could not move the video into place") }
        }
    }

    @Test
    fun aCutThatLandsEmptyIsReportedAsFailed() {
        val activity = screen()
        // The copy wrote a file, but an empty one: it moves into place and is
        // still no video.
        activity.trimMp4 = { _, _, _, partial, _, _ ->
            partial.writeBytes(ByteArray(0))
            Mp4Trimmer.Result(
                actualStartMs = 0L, durationMs = 10_000L,
                videoSamples = 300, audioSamples = 0
            )
        }
        openTrim(activity)
        setSpan("0", "300")

        button("Export MP4").performClick()

        awaitUntil("an empty MP4 was reported as saved: ${texts()}") {
            texts().any { it.contains("could not move the video into place") }
        }
    }

    @Test
    fun anExactCutThatLandsEmptyIsReportedAsFailed() {
        val activity = screen()
        activity.trimMp4Exact = { _, _, _, partial, _, _, _ ->
            partial.writeBytes(ByteArray(0))
            Mp4ExactTrimmer.Result(durationMs = 10_000L, videoSamples = 300, audioSamples = 0)
        }
        openTrim(activity)
        setSpan("0", "300")
        all(content(), android.widget.CheckBox::class.java).first().isChecked = true

        button("Export MP4").performClick()

        awaitUntil("an empty exact MP4 was reported as saved: ${texts()}") {
            texts().any { it.contains("could not move the video into place") }
        }
    }
}
