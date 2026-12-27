package com.vanipy.bidik

import android.app.Application
import android.content.Intent
import android.os.Looper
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

/**
 * The recording screen's status line, driven by the service's broadcasts, and
 * the button that takes you back to the clips.
 *
 * The service tells the screen what it is doing through a broadcast: a
 * countdown before the capture starts, recording with or without the sound that
 * was asked for, saved, failed, cancelled. No test ever sent one, so the whole
 * when was dark, and neither the back button nor the status it leaves behind
 * had been pressed.
 */
@RunWith(RobolectricTestRunner::class)
class ScreenRecordStatusBroadcastTest {

    private fun app(): Application = ApplicationProvider.getApplicationContext()

    private fun findBack(view: android.view.View): Button? {
        if (view is Button && view.contentDescription?.toString() == "Back to the clips") return view
        if (view is android.view.ViewGroup) {
            for (i in 0 until view.childCount) findBack(view.getChildAt(i))?.let { return it }
        }
        return null
    }

    private fun <T> field(activity: ScreenRecordActivity, name: String): T {
        val f = ScreenRecordActivity::class.java.getDeclaredField(name)
        f.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        return f.get(activity) as T
    }

    private fun screen(): ScreenRecordActivity =
        Robolectric.buildActivity(ScreenRecordActivity::class.java).setup().get()

    private fun status(activity: ScreenRecordActivity): String =
        field<TextView>(activity, "status").text.toString()

    private fun send(activity: ScreenRecordActivity, vararg extras: Pair<String, Any>) {
        val intent = Intent(ScreenRecordService.ACTION_STATUS).setPackage(activity.packageName)
        for ((key, value) in extras) {
            when (value) {
                is Int -> intent.putExtra(key, value)
                is Boolean -> intent.putExtra(key, value)
                else -> intent.putExtra(key, value.toString())
            }
        }
        app().sendBroadcast(intent)
        shadowOf(Looper.getMainLooper()).idle()
    }

    @Test
    fun theCountdownBeforeTheCaptureIsSaidOnScreen() {
        val activity = screen()

        send(
            activity,
            ScreenRecordService.EXTRA_STATE to ScreenRecordService.STATE_STARTING,
            ScreenRecordService.EXTRA_REMAINING_SEC to 3
        )

        assertEquals(
            "recording starts in 3s - switch to the screen to share",
            status(activity)
        )

        send(
            activity,
            ScreenRecordService.EXTRA_STATE to ScreenRecordService.STATE_STARTING,
            ScreenRecordService.EXTRA_REMAINING_SEC to -1
        )

        assertEquals("preparing the recorder...", status(activity))
    }

    @Test
    fun aCaptureWithoutTheSoundThatWasChosenSaysSo() {
        val activity = screen()

        send(
            activity,
            ScreenRecordService.EXTRA_STATE to ScreenRecordService.STATE_RECORDING,
            ScreenRecordService.EXTRA_SOUND_MISSING to true
        )

        assertEquals(
            "recording without the sound you chose (see the notification)",
            status(activity)
        )

        send(activity, ScreenRecordService.EXTRA_STATE to ScreenRecordService.STATE_RECORDING)

        assertTrue(
            "a plain recording must say it is recording: ${status(activity)}",
            status(activity).startsWith("recording the screen")
        )
    }

    @Test
    fun theEndOfACaptureIsSaidOnScreen() {
        val activity = screen()

        send(activity, ScreenRecordService.EXTRA_STATE to ScreenRecordService.STATE_SAVED)
        assertEquals("recording saved on this phone", status(activity))

        send(activity, ScreenRecordService.EXTRA_STATE to ScreenRecordService.STATE_FAILED)
        assertEquals("screen recording failed or was empty", status(activity))

        send(activity, ScreenRecordService.EXTRA_STATE to ScreenRecordService.STATE_CANCELED)
        assertEquals("recording canceled before it started", status(activity))
    }

    @Test
    fun theBackButtonClosesTheScreen() {
        val activity = screen()
        val back = findBack(activity.window.decorView)
        assertNotNull("no back button on the recording screen", back)

        back!!.performClick()

        assertTrue("the back button did not close the screen", activity.isFinishing)
    }
}
