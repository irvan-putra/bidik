package com.vanipy.bidik

import android.app.Application
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.net.Uri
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
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowAlertDialog
import java.io.File
import java.io.IOException

/**
 * The buttons on a saved recording's row, pressed rather than looked at.
 *
 * Every row builds six actions - Trim, Dub, Louder, Clean up, View, Share -
 * and each one's work is a lambda that only runs when a finger lands on it.
 * The render tests check the labels are there; these press them and check each
 * one reaches the screen or the app it is named for, with the right file.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MainActivityClipRowTest {

    private class FakeFrames : FrameSource {
        override fun durationMs(): Long = 20_000L
        override fun frameAt(timeUs: Long, maxWidthPx: Int): Bitmap {
            val bitmap = Bitmap.createBitmap(64, 36, Bitmap.Config.ARGB_8888)
            Canvas(bitmap).drawColor(Color.DKGRAY)
            return bitmap
        }

        override fun close() {}
    }

    private fun recording(name: String = "take.mp4"): File {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val dir = File(app.filesDir, "recordings").apply { mkdirs() }
        return File(dir, name).apply { writeBytes(ByteArray(64)) }
    }

    /** A home screen already showing the row for [name]. */
    private fun screen(name: String = "take.mp4"): MainActivity {
        recording(name)
        return Robolectric.buildActivity(MainActivity::class.java).setup().get().apply {
            workDispatcher = kotlinx.coroutines.Dispatchers.Unconfined
            fileUri = { file ->
                Uri.parse("content://com.vanipy.bidik.fileprovider/recordings/" + file.name)
            }
            trimFrameSource = { FakeFrames() }
            seamGrid = { _, _ -> ByteArray(LoopAnalyzer.GRID_W * LoopAnalyzer.GRID_H) { 7 } }
        }
    }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    private fun status(activity: MainActivity): String {
        val field = MainActivity::class.java.getDeclaredField("status")
        field.isAccessible = true
        return (field.get(activity) as TextView).text.toString()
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

    private fun press(activity: MainActivity, label: String) {
        val button = findButton(activity.window.decorView, label)
        assertNotNull("no $label button on the clip row", button)
        button!!.performClick()
        idle()
    }

    @Suppress("DEPRECATION")
    private fun chooserTarget(intent: Intent?): Intent {
        assertNotNull("nothing was started", intent)
        assertEquals(
            "the recording was not offered through a chooser",
            Intent.ACTION_CHOOSER, intent!!.action
        )
        val target = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
        assertNotNull("the chooser carried no target", target)
        return target!!
    }

    @Suppress("DEPRECATION")
    private fun streamOf(intent: Intent): Uri {
        val uri = intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM) ?: intent.data
        assertNotNull("the intent carried no recording", uri)
        return uri!!
    }

    @Test
    fun theTrimButtonOpensTheTrimScreenForThatRow() {
        val activity = screen()

        press(activity, "Trim")

        val dialog = ShadowAlertDialog.getShownDialogs().lastOrNull { it.isShowing }
        assertNotNull("the Trim button opened nothing", dialog)
        assertEquals("trim take.mp4", shadowOf(dialog!!).title?.toString())

        val field = MainActivity::class.java.getDeclaredField("trimDialogViews")
        field.isAccessible = true
        assertNotNull(
            "the trim screen must publish its views while it is open",
            field.get(activity)
        )
    }

    @Test
    fun theDubButtonOpensTheDubScreenForThatRow() {
        val activity = screen()

        press(activity, "Dub")

        val started = shadowOf(activity).nextStartedActivityForResult
        assertNotNull("the Dub button opened nothing", started)
        assertEquals(DubActivity::class.java.name, started!!.intent.component?.className)
        assertEquals("take.mp4", started.intent.getStringExtra(DubActivity.EXTRA_SOURCE))
    }

    @Test
    fun theLouderButtonMeasuresThatRowAndSaysWhenItCannot() {
        val activity = screen()
        activity.planLoudness = { throw IOException("no audio track") }

        press(activity, "Louder")

        assertEquals("the sound of that recording could not be read", status(activity))
    }

    @Test
    fun theCleanUpButtonMeasuresThatRowAndSaysWhenItCannot() {
        val activity = screen()
        activity.planCleaner = { throw IOException("no audio track") }

        press(activity, "Clean up")

        assertEquals("the sound of that recording could not be read", status(activity))
    }

    @Test
    fun theViewButtonHandsTheRowToAViewer() {
        val activity = screen()

        press(activity, "View")

        val target = chooserTarget(shadowOf(activity).nextStartedActivity)
        assertEquals(Intent.ACTION_VIEW, target.action)
        assertEquals("video/mp4", target.type)
        assertTrue(
            "the viewer must be given the recording: ${streamOf(target)}",
            streamOf(target).toString().endsWith("take.mp4")
        )
        assertTrue(
            "the viewer needs a read grant",
            target.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0
        )
    }

    @Test
    fun theShareButtonOffersTheRowToAnotherApp() {
        val activity = screen()

        press(activity, "Share")

        val target = chooserTarget(shadowOf(activity).nextStartedActivity)
        assertEquals(Intent.ACTION_SEND, target.action)
        assertEquals("video/mp4", target.type)
        assertTrue(
            "the share must carry the recording: ${streamOf(target)}",
            streamOf(target).toString().endsWith("take.mp4")
        )
        assertTrue(
            "a share needs a read grant",
            target.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0
        )
    }
}
