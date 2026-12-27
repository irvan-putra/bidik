package com.vanipy.bidik

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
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
 * Two things the suite reads but never does: the Diagnostics button on the
 * title row, and a GIF handed to a viewer.
 *
 * The diagnostics tests call the screen's method directly, so the button's own
 * work - the one line that decides what a tap does - had never run. And every
 * preview test so far previewed an mp4, so the arm that tells the viewer a GIF
 * is an image had never run either. Both are one tap away for the person using
 * the screen.
 */
@RunWith(RobolectricTestRunner::class)
class MainActivityControlsTest {

    private fun screen(): MainActivity =
        Robolectric.buildActivity(MainActivity::class.java).setup().get().apply {
            fileUri = { file ->
                Uri.parse("content://com.vanipy.bidik.fileprovider/recordings/" + file.name)
            }
        }

    private fun recording(name: String): File {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val dir = File(app.filesDir, "recordings").apply { mkdirs() }
        return File(dir, name).apply { writeBytes(ByteArray(64)) }
    }

    private fun findButton(view: View, label: String): Button? {
        if (view is Button && view.text.toString() == label) return view
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                findButton(view.getChildAt(i), label)?.let { return it }
            }
        }
        return null
    }

    @Test
    fun theDiagnosticsButtonOpensTheDiagnosticsDialog() {
        val activity = screen()
        val button = findButton(activity.window.decorView, "Diagnostics")
        assertNotNull("no Diagnostics button on the title row", button)

        button!!.performClick()

        assertNotNull(
            "the Diagnostics button opened nothing",
            ShadowAlertDialog.getLatestAlertDialog()
        )
    }

    @Test
    @Suppress("DEPRECATION")
    fun previewingAGifTellsTheViewerItIsAnImage() {
        recording("loop.gif")
        val activity = screen()
        val row = findButton(activity.window.decorView, "View")
        assertNotNull("the GIF has no row to view from", row)

        row!!.performClick()

        val started = shadowOf(activity).nextStartedActivity
        assertNotNull("the View button opened nothing", started)
        assertEquals(Intent.ACTION_CHOOSER, started!!.action)
        val target = started.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
        assertNotNull("the chooser carried no target", target)
        assertEquals(Intent.ACTION_VIEW, target!!.action)
        assertEquals("a GIF must be handed over as an image", "image/gif", target.type)
        val uri = target.getParcelableExtra<Uri>(Intent.EXTRA_STREAM) ?: target.data
        assertNotNull("the viewer was given no file", uri)
        assertTrue(
            "the viewer must be given the GIF: $uri",
            uri!!.toString().endsWith("loop.gif")
        )
    }
}
