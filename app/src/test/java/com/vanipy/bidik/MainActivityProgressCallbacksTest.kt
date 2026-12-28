package com.vanipy.bidik

import android.app.AlertDialog
import android.app.Application
import android.os.Looper
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowAlertDialog
import java.io.File

/**
 * The percentage a louder or cleaned copy reports while it runs.
 *
 * Both flows hand their work a progress callback that puts "making it
 * louder... 42%" on the status line, so a long boost is not a screen that looks
 * stuck. The tests around them cover what is said when the copy is saved or
 * fails, but nothing had ever made the callback fire mid-run.
 *
 * The work only starts once the confirmation is accepted, and the percentage is
 * posted to the main looper from inside the work, so the test presses the
 * dialog's button and idles the looper before reading the status.
 */
@RunWith(RobolectricTestRunner::class)
class MainActivityProgressCallbacksTest {

    private fun screen(): MainActivity =
        Robolectric.buildActivity(MainActivity::class.java).setup().get().apply {
            workDispatcher = kotlinx.coroutines.Dispatchers.Unconfined
        }

    private fun recording(name: String = "take.mp4"): File {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val dir = File(app.filesDir, "recordings").apply { mkdirs() }
        return File(dir, name).apply { writeBytes(ByteArray(64)) }
    }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    private fun status(activity: MainActivity): String {
        val field = MainActivity::class.java.getDeclaredField("status")
        field.isAccessible = true
        return (field.get(activity) as TextView).text.toString()
    }

    /** Accepts whatever confirmation is on screen. */
    private fun acceptTheConfirmation() {
        val dialog: AlertDialog = ShadowAlertDialog.getLatestAlertDialog()
            ?: error("no confirmation was shown")
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        idle()
    }

    private fun plan() = AudioLoudness.Plan(
        AudioLoudness.Levels(peakDb = -20.0, meanDb = -30.0, hasAudio = true, durationMs = 4_000),
        gain = 6.0
    )

    @Test
    fun aLouderCopyReportsHowFarAlongItIs() {
        val activity = screen()
        val seen = mutableListOf<String>()
        activity.boostLoudness = { _, _, _, onProgress ->
            onProgress(50, 100)
            idle()
            seen.add(status(activity))
            AudioLoudness.Result(
                beforeDb = -20.0, afterDb = -14.0, gainDb = 6.0,
                durationMs = 4_000, audioSamples = 4_000, videoSamples = 120
            )
        }

        activity.confirmLouderForTest(recording(), plan())
        idle()
        acceptTheConfirmation()

        assertTrue(
            "the boost never reported a percentage: $seen",
            seen.any { it.contains("50%") }
        )
    }

    @Test
    fun aCleanedCopyReportsHowFarAlongItIs() {
        val activity = screen()
        val seen = mutableListOf<String>()
        activity.planCleaner = {
            SoundCleaner.Plan(
                levels = SoundCleaner.Levels(
                    peakDb = -20.0, meanDb = -30.0, hasAudio = true, durationMs = 4_000
                ),
                usable = true,
                reason = ""
            )
        }
        activity.cleanSound = { _, _, onProgress ->
            onProgress(30, 100)
            idle()
            seen.add(status(activity))
            SoundCleaner.Result(
                beforeDb = -20.0, afterDb = -16.0, durationMs = 4_000,
                audioSamples = 4_000, videoSamples = 120,
                framesProcessed = 40, framesWithVoice = 38
            )
        }

        activity.startCleaning(recording())
        idle()
        acceptTheConfirmation()

        assertTrue(
            "the cleaning never reported a percentage: $seen",
            seen.any { it.contains("30%") }
        )
    }

    /**
     * A source that reports progress without a total. The percentage is worked
     * out from the two numbers, so the screen has to have an answer for a total
     * it cannot divide by.
     */
    @Test
    fun aLouderCopyWithNoTotalSaysZeroPercent() {
        val activity = screen()
        val seen = mutableListOf<String>()
        activity.boostLoudness = { _, _, _, onProgress ->
            onProgress(0L, 0L)
            idle()
            seen.add(status(activity))
            AudioLoudness.Result(
                beforeDb = -20.0, afterDb = -14.0, gainDb = 6.0,
                durationMs = 4_000, audioSamples = 4_000, videoSamples = 120
            )
        }

        activity.confirmLouderForTest(recording(), plan())
        idle()
        acceptTheConfirmation()

        assertTrue(
            "a boost with no total did not say 0%: $seen",
            seen.any { it.endsWith(" 0%") }
        )
    }

    @Test
    fun aCleanedCopyWithNoTotalSaysZeroPercent() {
        val activity = screen()
        val seen = mutableListOf<String>()
        activity.planCleaner = {
            SoundCleaner.Plan(
                levels = SoundCleaner.Levels(
                    peakDb = -20.0, meanDb = -30.0, hasAudio = true, durationMs = 4_000
                ),
                usable = true,
                reason = ""
            )
        }
        activity.cleanSound = { _, _, onProgress ->
            onProgress(0L, 0L)
            idle()
            seen.add(status(activity))
            SoundCleaner.Result(
                beforeDb = -20.0, afterDb = -16.0, durationMs = 4_000,
                audioSamples = 4_000, videoSamples = 120,
                framesProcessed = 40, framesWithVoice = 38
            )
        }

        activity.startCleaning(recording())
        idle()
        acceptTheConfirmation()

        assertTrue(
            "a cleaning with no total did not say 0%: $seen",
            seen.any { it.endsWith(" 0%") }
        )
    }
}
