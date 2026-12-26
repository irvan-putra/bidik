package com.vanipy.bidik

import android.app.Application
import android.content.Intent
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.Button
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
import java.io.File
import java.io.RandomAccessFile

/**
 * The home screen's own buttons and the sizes it prints: the camera and screen
 * recording entries open their screens, a recording over a megabyte is shown in
 * megabytes, and a clip whose first and last frame cannot be compared still
 * exports rather than blocking on a check that never answered.
 */
@RunWith(RobolectricTestRunner::class)
class MainActivityHomeTest {

    private fun app(): Application = ApplicationProvider.getApplicationContext()

    private fun screen(): MainActivity =
        Robolectric.buildActivity(MainActivity::class.java).setup().get().apply {
            workDispatcher = kotlinx.coroutines.Dispatchers.Unconfined
        }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    /**
     * Waits for the screen to reach a state instead of counting idles: the
     * export runs on a dispatcher and comes back to the main looper, so how
     * many hops it takes is not something a test should know.
     */
    private fun awaitUntil(message: String, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 5_000
        while (System.currentTimeMillis() < deadline) {
            idle()
            if (condition()) return
            Thread.sleep(5)
        }
        assertTrue(message, condition())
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

    private fun button(root: View, label: String): Button =
        all(root, Button::class.java).first { it.text.toString() == label }

    @Test
    fun theCameraEntryOpensTheCameraScreen() {
        val activity = screen()

        button(activity.window.decorView, "Camera").performClick()

        val started = shadowOf(activity).nextStartedActivity
        assertNotNull("the camera entry opened nothing", started)
        assertEquals(TeleprompterActivity::class.java.name, started.component?.className)
    }

    @Test
    fun theScreenRecordingEntryOpensTheRecorderScreen() {
        val activity = screen()

        button(activity.window.decorView, "Screen recording").performClick()

        val started = shadowOf(activity).nextStartedActivity
        assertNotNull("the screen recording entry opened nothing", started)
        assertEquals(ScreenRecordActivity::class.java.name, started.component?.className)
    }

    @Test
    fun aRecordingOverAMegabyteIsShownInMegabytes() {
        val activity = screen()
        val dir = File(app().filesDir, "recordings").apply { mkdirs() }
        val big = File(dir, "long-take.mp4")
        RandomAccessFile(big, "rw").use { it.setLength(3L * 1024L * 1024L) }

        activity.renderClips()
        idle()

        val labels = all(activity.window.decorView, TextView::class.java).map { it.text.toString() }
        assertTrue("no size in megabytes was shown: $labels",
            labels.any { it.contains("long-take.mp4") && it.contains("MB") })
    }

    @Test
    fun aClipWhoseEndsCannotBeComparedStillExports() {
        val activity = screen()
        var exported = false
        activity.seamGrid = { _, _ -> null }
        activity.trimFrameSource = { FakeFrames() }
        activity.gifExport = { _, _, _, partial, _, _ ->
            exported = true
            partial.writeBytes(ByteArray(8))
            GifExporter.Outcome(frames = 4, width = 32, height = 18, bytes = 8, durationMs = 100L)
        }

        activity.showTrimExport(File(File(app().filesDir, "recordings").apply { mkdirs() },
            "take.mp4").apply { writeBytes(ByteArray(16)) })
        idle()
        val dialog = org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog()!!
        val fields = all(dialog.window!!.decorView, android.widget.EditText::class.java)
        fields[0].setText("0")
        fields[1].setText("30")
        button(dialog.window!!.decorView, "Export GIF").performClick()

        awaitUntil("a clip whose ends could not be compared did not export") { exported }
    }

    private class FakeFrames : FrameSource {
        override fun durationMs(): Long = 2_000L
        override fun frameAt(timeUs: Long, maxWidthPx: Int): android.graphics.Bitmap? = null
        override fun close() {}
    }
}
