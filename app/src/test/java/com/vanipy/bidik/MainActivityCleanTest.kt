package com.vanipy.bidik

import android.app.Application
import android.os.Looper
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
import org.robolectric.shadows.ShadowAlertDialog
import java.io.File
import java.io.IOException

/**
 * The cleaned copy: what the screen says when the sound cannot be read, when
 * there is nothing worth cleaning, when it asks first, and what the new file is
 * called when it is saved or when cleaning fails.
 */
@RunWith(RobolectricTestRunner::class)
class MainActivityCleanTest {

    private fun screen(): MainActivity =
        Robolectric.buildActivity(MainActivity::class.java).setup().get().apply {
            workDispatcher = kotlinx.coroutines.Dispatchers.Unconfined
        }

    private fun recording(name: String = "take.mp4"): File {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val dir = File(app.filesDir, "recordings").apply { mkdirs() }
        return File(dir, name).apply { writeBytes(byteArrayOf(1, 2, 3, 4)) }
    }

    private fun plan(usable: Boolean, reason: String = "", peak: Double = -18.0) =
        SoundCleaner.Plan(
            SoundCleaner.Levels(peak, peak - 12.0, hasAudio = true, durationMs = 5_000L),
            usable,
            reason
        )

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    private fun status(activity: MainActivity): String {
        val field = MainActivity::class.java.getDeclaredField("status")
        field.isAccessible = true
        return (field.get(activity) as TextView).text.toString()
    }

    private fun title(): String? =
        ShadowAlertDialog.getLatestAlertDialog()?.let { shadowOf(it).title?.toString() }

    @Test
    fun aRecordingWhoseSoundCannotBeReadSaysSo() {
        val activity = screen()
        activity.planCleaner = { throw IOException("no audio track") }

        activity.startCleaning(recording())
        idle()

        assertEquals("the sound of that recording could not be read", status(activity))
    }

    @Test
    fun aRecordingWithNothingToCleanSaysWhyAndOffersNothing() {
        val activity = screen()
        activity.planCleaner = {
            plan(usable = false, reason = "this recording has no speech in it to clean")
        }

        activity.startCleaning(recording())
        idle()

        assertEquals("this recording has no speech in it to clean", status(activity))
        assertEquals("nothing to clean", title())
    }

    @Test
    fun aRecordingWorthCleaningIsAskedAboutFirst() {
        val activity = screen()
        activity.planCleaner = { plan(usable = true) }

        activity.startCleaning(recording("room.mp4"))
        idle()

        assertEquals("the measurement was left on screen under the dialog",
            "", status(activity))
        assertEquals("remove background noise from room.mp4?", title())
    }

    @Test
    fun leavingTheCleaningConfirmationMakesNothing() {
        val activity = screen()
        activity.planCleaner = { plan(usable = true) }
        val file = recording("room.mp4")
        val before = File(activity.filesDir, "recordings").list()?.size ?: 0

        activity.startCleaning(file)
        idle()
        ShadowAlertDialog.getLatestAlertDialog()!!
            .getButton(android.app.AlertDialog.BUTTON_NEGATIVE).performClick()
        idle()

        assertEquals("the confirmation left its message on screen", "", status(activity))
        assertEquals("a cleaned copy was written after he cancelled",
            before, File(activity.filesDir, "recordings").list()?.size ?: 0)
    }

    @Test
    fun aCleanedCopyThatIsSavedIsNamedOnScreen() {
        val activity = screen()
        activity.planCleaner = { plan(usable = true) }
        activity.cleanSound = { _, _, onProgress ->
            onProgress(500L, 1_000L)
            SoundCleaner.Result(
                beforeDb = -18.0, afterDb = -24.0, durationMs = 5_000L,
                audioSamples = 80_000, videoSamples = 150,
                framesProcessed = 250, framesWithVoice = 200
            )
        }

        activity.startCleaning(recording("room.mp4"))
        idle()
        val dialog = ShadowAlertDialog.getLatestAlertDialog()
        assertNotNull("the confirmation was not shown", dialog)
        dialog!!.getButton(android.app.AlertDialog.BUTTON_POSITIVE).performClick()
        idle()

        assertTrue("the cleaned copy was not named: ${status(activity)}",
            status(activity).startsWith("cleaned copy saved: "))
        assertTrue("the screen did not report the peak: ${status(activity)}",
            status(activity).contains("-18 dB to -24 dB"))
    }

    @Test
    fun aCleanedCopyThatFailsSaysTheOriginalIsUntouched() {
        val activity = screen()
        activity.planCleaner = { plan(usable = true) }
        activity.cleanSound = { _, _, _ -> throw IOException("the encoder refused") }

        activity.startCleaning(recording("room.mp4"))
        idle()
        ShadowAlertDialog.getLatestAlertDialog()
            ?.getButton(android.app.AlertDialog.BUTTON_POSITIVE)?.performClick()
        idle()

        assertEquals("the cleaned copy could not be saved; the original is untouched",
            status(activity))
    }
}
