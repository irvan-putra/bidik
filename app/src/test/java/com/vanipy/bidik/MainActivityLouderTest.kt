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
 * The louder copy: what the screen says when the sound cannot be read, when
 * there is no sound to raise, when it is already loud enough, and what happens
 * to the new file when the boost is saved or fails.
 */
@RunWith(RobolectricTestRunner::class)
class MainActivityLouderTest {

    private fun screen(): MainActivity =
        Robolectric.buildActivity(MainActivity::class.java).setup().get().apply {
            workDispatcher = kotlinx.coroutines.Dispatchers.Unconfined
        }

    private fun recording(name: String = "take.mp4"): File {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val dir = File(app.filesDir, "recordings").apply { mkdirs() }
        return File(dir, name).apply { writeBytes(byteArrayOf(1, 2, 3, 4)) }
    }

    private fun plan(peak: Double, mean: Double, hasAudio: Boolean, gain: Double) =
        AudioLoudness.Plan(
            AudioLoudness.Levels(peak, mean, hasAudio, 5_000L),
            gain
        )

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    private fun status(activity: MainActivity): String {
        val field = MainActivity::class.java.getDeclaredField("status")
        field.isAccessible = true
        return (field.get(activity) as TextView).text.toString()
    }

    private fun title(): String? =
        ShadowAlertDialog.getLatestAlertDialog()?.let { shadowOf(it).title?.toString() }

    private fun setStatus(activity: MainActivity, text: String) {
        val field = MainActivity::class.java.getDeclaredField("status")
        field.isAccessible = true
        (field.get(activity) as TextView).text = text
    }

    @Test
    fun aRecordingWhoseSoundCannotBeReadSaysSo() {
        val activity = screen()
        activity.planLoudness = { throw IOException("no audio track") }

        activity.startLouder(recording())
        idle()

        assertEquals("the sound of that recording could not be read", status(activity))
    }

    /**
     * The real measurement on a file with no audio track: it does not throw,
     * it reports no sound, and the screen says there is nothing to raise.
     */
    @Test
    fun theRealMeasurementOfAFileWithNoTrackSaysThereIsNoSound() {
        val activity = screen()

        activity.startLouder(recording("notes.txt"))
        idle()

        assertEquals("that recording has no sound to make louder", status(activity))
    }

    @Test
    fun aRecordingWithNoSoundIsNotOfferedALouderCopy() {
        val activity = screen()
        activity.planLoudness = { plan(-120.0, -120.0, hasAudio = false, gain = 4.0) }

        activity.startLouder(recording())
        idle()

        assertEquals("that recording has no sound to make louder", status(activity))
        assertEquals("no sound to raise", title())
    }

    @Test
    fun aRecordingAlreadyLoudEnoughSaysSoAndChangesNothing() {
        val activity = screen()
        activity.planLoudness = { plan(-0.5, -12.0, hasAudio = true, gain = 1.0) }

        activity.startLouder(recording())
        idle()

        assertEquals("the sound is already loud enough", status(activity))
        assertEquals("already loud enough", title())
    }

    @Test
    fun aQuietRecordingIsMeasuredAndThenAskedAbout() {
        val activity = screen()
        activity.planLoudness = { plan(-18.0, -30.0, hasAudio = true, gain = 4.0) }

        activity.startLouder(recording("quiet.mp4"))
        idle()

        assertEquals("the measurement was left on screen under the dialog",
            "", status(activity))
        assertEquals("make quiet.mp4 louder?", title())
    }

    @Test
    fun leavingTheConfirmationMakesNothing() {
        val activity = screen()
        val file = recording("quiet.mp4")
        val before = File(activity.filesDir, "recordings").list()?.size ?: 0

        activity.confirmLouderForTest(file, plan(-18.0, -30.0, hasAudio = true, gain = 4.0))
        idle()
        ShadowAlertDialog.getLatestAlertDialog()!!
            .getButton(android.app.AlertDialog.BUTTON_NEGATIVE).performClick()
        idle()

        assertEquals("the confirmation left its message on screen", "", status(activity))
        assertEquals("a louder copy was written after he cancelled",
            before, File(activity.filesDir, "recordings").list()?.size ?: 0)
    }

    /**
     * The other way out of the confirmation: the dialog is dismissed instead of
     * answered. The status line is already clear when the dialog opens, so this
     * puts a message there first - otherwise a missing listener and a working
     * one would look exactly the same.
     */
    @Test
    fun dismissingTheLouderConfirmationClearsWhatIsLeftOnScreen() {
        val activity = screen()
        activity.confirmLouderForTest(
            recording("quiet.mp4"), plan(-18.0, -30.0, hasAudio = true, gain = 4.0)
        )
        idle()
        setStatus(activity, "measuring the sound...")

        ShadowAlertDialog.getLatestAlertDialog()!!.cancel()
        idle()

        assertEquals("a dismissed confirmation left its message on screen",
            "", status(activity))
    }

    @Test
    fun aLouderCopyThatIsSavedIsNamedOnScreen() {
        val activity = screen()
        activity.planLoudness = { plan(-18.0, -30.0, hasAudio = true, gain = 4.0) }
        activity.boostLoudness = { _, _, gain, onProgress ->
            onProgress(500L, 1_000L)
            AudioLoudness.Result(
                beforeDb = -18.0, afterDb = -6.0, gainDb = AudioGain.dbOf(gain),
                durationMs = 5_000L, audioSamples = 80_000, videoSamples = 150
            )
        }

        activity.startLouder(recording("quiet.mp4"))
        idle()
        val dialog = ShadowAlertDialog.getLatestAlertDialog()
        assertNotNull("the confirmation was not shown", dialog)
        dialog!!.getButton(android.app.AlertDialog.BUTTON_POSITIVE).performClick()
        idle()

        assertTrue("the saved copy was not named: ${status(activity)}",
            status(activity).startsWith("louder copy saved: "))
        assertTrue("the screen did not report the peaks: ${status(activity)}",
            status(activity).contains("-18 dB to -6 dB"))
    }

    /**
     * The real boost refuses a file with no audio track to raise, rather than
     * writing a copy that claims to be louder.
     */
    @Test
    fun theRealBoostRefusesAFileWithNoSound() {
        val activity = screen()
        val file = recording("quiet.mp4")
        val target = File(activity.filesDir, "louder.mp4")

        val thrown = try {
            activity.boostLoudness(file, target, 2.0) { _, _ -> }
            null
        } catch (e: Exception) {
            e
        }

        assertNotNull("the real boost wrote a copy of a file with no sound", thrown)
        assertTrue("no louder copy was expected on disk", !target.exists())
    }

    @Test
    fun aLouderCopyThatFailsSaysTheOriginalIsUntouched() {
        val activity = screen()
        activity.planLoudness = { plan(-18.0, -30.0, hasAudio = true, gain = 4.0) }
        activity.boostLoudness = { _, _, _, _ -> throw IOException("the encoder refused") }

        activity.startLouder(recording("quiet.mp4"))
        idle()
        ShadowAlertDialog.getLatestAlertDialog()
            ?.getButton(android.app.AlertDialog.BUTTON_POSITIVE)?.performClick()
        idle()

        assertEquals("the louder copy could not be saved; the original is untouched",
            status(activity))
    }
}
