package com.vanipy.bidik

import android.app.Application
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowAlertDialog
import java.io.File

/**
 * Two controls the suite reaches around: the diagnostics dialog's own Share
 * button, and the end field on the trim screen.
 *
 * The diagnostics tests call the screen's share method directly, so the button
 * inside the dialog had never been pressed - the one thing a person taps to get
 * the log off the phone. And the trim tests move the start field and leave it,
 * so the end field's listener, which does the same work for the other end of
 * the span, had never run.
 */
@RunWith(RobolectricTestRunner::class)
class MainActivityTrimAndDiagnosticsControlsTest {

    private fun screen(): MainActivity =
        Robolectric.buildActivity(MainActivity::class.java).setup().get().apply {
            workDispatcher = kotlinx.coroutines.Dispatchers.Unconfined
            fileUri = { file ->
                Uri.parse("content://com.vanipy.bidik.fileprovider/recordings/" + file.name)
            }
        }

    private fun recording(name: String = "take.mp4"): File {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val dir = File(app.filesDir, "recordings").apply { mkdirs() }
        return File(dir, name).apply { writeBytes(ByteArray(64)) }
    }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    private fun <T : View> all(view: View, type: Class<T>): List<T> {
        val found = mutableListOf<T>()
        fun walk(v: View) {
            if (type.isInstance(v)) found.add(type.cast(v))
            if (v is ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i))
        }
        walk(view)
        return found
    }

    private fun findButton(view: View, label: String): Button? =
        all(view, Button::class.java).firstOrNull { it.text.toString() == label }

    @Test
    fun theDiagnosticsDialogsShareButtonSendsTheLogOn() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        DiagLog.log(app, "capture", "failed", detail = "category=page_load_failed_or_timed_out")
        val activity = screen()
        activity.showDiagnostics()
        val dialog = ShadowAlertDialog.getLatestAlertDialog()
        assertNotNull("the diagnostics dialog did not open", dialog)

        val share = findButton(dialog!!.window!!.decorView, "Share full log")
        assertNotNull("the dialog has no Share full log button", share)
        share!!.performClick()
        idle()

        val started = shadowOf(activity).nextStartedActivity
        assertNotNull("Share full log opened nothing", started)
        assertTrue(
            "the log must be offered through a chooser: ${started!!.action}",
            started.action == Intent.ACTION_CHOOSER
        )
        @Suppress("DEPRECATION")
        val target = started.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
        assertNotNull("the chooser carried no target", target)
        assertTrue(
            "the log must be shared as plain text: ${target!!.type}",
            target.type == "text/plain"
        )
        @Suppress("DEPRECATION")
        val shared = target.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
        assertNotNull("the log was not attached to the intent", shared)
        // The app names the file after the minute it exported in. Take the name
        // from the intent instead of stamping a second one here: a second stamp
        // taken across a minute boundary names a file that was never written.
        val name = shared!!.lastPathSegment!!
        val exported = File(activity.cacheDir, "diagnostics/$name")
        assertTrue("the shared log was never written: $name", exported.exists())
        assertTrue("the shared log is empty", exported.readText().isNotBlank())
    }

    @Test
    fun typingAnEndFrameAndLeavingTheFieldMovesTheHandles() {
        val activity = screen()
        activity.trimFrameSource = { FakeFrames(10_000L) }
        val asked = mutableListOf<Long>()
        activity.previewFrame = { _, timeMs, _ ->
            asked.add(timeMs)
            Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
        }
        activity.showTrimExport(recording())
        idle()
        val dialog = ShadowAlertDialog.getShownDialogs().lastOrNull { it.isShowing }
        assertNotNull("the trim screen did not open", dialog)
        val fields = all(dialog!!.window!!.decorView, EditText::class.java)
        assertTrue("the trim screen has no frame fields", fields.size >= 2)
        fields[0].setText("10")
        fields[1].setText("40")

        fields[1].requestFocus()
        fields[1].clearFocus()
        idle()

        assertTrue(
            "leaving the end field must move the span to the typed frame: asked $asked",
            asked.contains(333L)
        )
    }

    private class FakeFrames(private val duration: Long) : FrameSource {
        override fun durationMs(): Long = duration
        override fun frameAt(timeUs: Long, maxWidthPx: Int): Bitmap =
            Bitmap.createBitmap(64, 36, Bitmap.Config.ARGB_8888)
        override fun close() {}
    }
}
