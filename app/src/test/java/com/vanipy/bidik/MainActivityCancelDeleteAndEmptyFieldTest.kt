package com.vanipy.bidik

import android.app.Application
import android.graphics.Bitmap
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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

/**
 * Three things the home screen can do that nothing has done yet: cancel the
 * cleaning confirmation, delete a recording for real, and leave a frame field
 * empty on the trim screen.
 *
 * The louder confirmation has a test for its cancel; the cleaning one, which
 * carries the same promise that no status is left behind, had none. The delete
 * confirmation was only ever checked to appear, never to remove the file. And
 * an emptied frame field, which the dialog's own field can deliver, had never
 * been left empty and then left alone.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MainActivityCancelDeleteAndEmptyFieldTest {

    private fun app(): Application = ApplicationProvider.getApplicationContext()

    private fun screen(): MainActivity =
        Robolectric.buildActivity(MainActivity::class.java).setup().get().apply {
            workDispatcher = kotlinx.coroutines.Dispatchers.Unconfined
        }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    private fun recording(name: String = "take.mp4", bytes: Int = 64): File {
        val dir = File(app().filesDir, "recordings").apply { mkdirs() }
        return File(dir, name).apply { writeBytes(ByteArray(bytes)) }
    }

    private fun status(activity: MainActivity): String {
        val f = MainActivity::class.java.getDeclaredField("status")
        f.isAccessible = true
        return (f.get(activity) as TextView).text.toString()
    }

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
    fun cancellingTheCleaningConfirmationLeavesNoStatusBehind() {
        val activity = screen()
        activity.planCleaner = {
            SoundCleaner.Plan(
                levels = SoundCleaner.Levels(
                    peakDb = -20.0, meanDb = -30.0, hasAudio = true, durationMs = 4_000
                ),
                usable = true,
                reason = ""
            )
        }
        activity.startCleaning(recording())
        idle()
        val dialog = ShadowAlertDialog.getLatestAlertDialog()
        assertNotNull("the cleaning confirmation never opened", dialog)

        dialog!!.cancel()
        idle()

        assertFalse(
            "a cancelled confirmation must leave no status behind: '${status(activity)}'",
            status(activity).startsWith("measuring")
        )
    }

    @Test
    fun deletingARecordingRemovesItFromThePhone() {
        val file = recording("gone.mp4")
        val activity = screen()
        val delete = findButton(activity.window.decorView, "Delete")
        assertNotNull("no Delete action on the row", delete)

        delete!!.performClick()
        idle()
        val dialog = ShadowAlertDialog.getLatestAlertDialog()
        assertNotNull("delete did not ask first", dialog)
        dialog!!.getButton(android.app.AlertDialog.BUTTON_POSITIVE).performClick()
        idle()

        assertFalse("the file is still on the phone", file.exists())
        assertTrue(
            "the list must be redrawn after a delete",
            findButton(activity.window.decorView, "Delete") == null
        )
    }

    @Test
    fun leavingAFrameFieldEmptyLeavesTheSpanAlone() {
        val activity = screen()
        activity.trimFrameSource = { FakeFrames(10_000L) }
        activity.previewFrame = { _, _, _ -> Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888) }
        activity.showTrimExport(recording())
        idle()
        val dialog = ShadowAlertDialog.getShownDialogs().lastOrNull { it.isShowing }
        assertNotNull("the trim screen did not open", dialog)
        val fields = all(dialog!!.window!!.decorView, EditText::class.java)
        assertTrue("the trim screen has no frame fields", fields.size >= 2)

        fields[0].setText("")
        fields[0].requestFocus()
        fields[0].clearFocus()
        idle()

        assertTrue("an empty field must not be filled with a guess", fields[0].text.toString().isEmpty())
    }

    /**
     * The other empty field. The start field has a test of its own; the end
     * field's `?: return` had never been reached, and a span that moves while
     * the end reads blank would cut at a time nobody asked for.
     */
    @Test
    fun leavingTheEndFrameFieldEmptyLeavesTheSpanAlone() {
        val activity = screen()
        activity.trimFrameSource = { FakeFrames(10_000L) }
        activity.previewFrame = { _, _, _ -> Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888) }
        activity.showTrimExport(recording())
        idle()
        val dialog = ShadowAlertDialog.getShownDialogs().lastOrNull { it.isShowing }
        assertNotNull("the trim screen did not open", dialog)
        val fields = all(dialog!!.window!!.decorView, EditText::class.java)
        assertTrue("the trim screen has no frame fields", fields.size >= 2)

        fields[0].setText("0")
        fields[1].setText("")
        fields[1].requestFocus()
        fields[1].clearFocus()
        idle()

        assertTrue("an empty end field must not be filled with a guess",
            fields[1].text.toString().isEmpty())
        assertEquals("the start field was changed while the end read blank",
            "0", fields[0].text.toString())
    }

    private class FakeFrames(private val duration: Long) : FrameSource {
        override fun durationMs(): Long = duration
        override fun frameAt(timeUs: Long, maxWidthPx: Int): Bitmap =
            Bitmap.createBitmap(64, 36, Bitmap.Config.ARGB_8888)
        override fun close() {}
    }
}
