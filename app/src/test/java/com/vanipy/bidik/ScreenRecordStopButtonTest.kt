package com.vanipy.bidik

import android.app.Application
import android.os.Looper
import android.widget.Button
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/**
 * What the Record button does while a recording is already running.
 *
 * The same button starts and stops: while a capture is active it says so, and
 * pressing it asks the service to stop rather than opening the consent prompt
 * again. Every test so far pressed it with nothing running, so the stop arm and
 * the label that goes with it had never run.
 */
@RunWith(RobolectricTestRunner::class)
class ScreenRecordStopButtonTest {

    private fun app(): Application = ApplicationProvider.getApplicationContext()

    private fun <T> field(activity: ScreenRecordActivity, name: String): T {
        val f = ScreenRecordActivity::class.java.getDeclaredField(name)
        f.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        return f.get(activity) as T
    }

    private fun screen(): ScreenRecordActivity =
        Robolectric.buildActivity(ScreenRecordActivity::class.java).setup().get()

    @Test
    fun theButtonSaysStopWhileARecordingIsRunning() {
        RecordingStore.setActive(app(), "take.mp4")
        val activity = screen()

        activity.renderPanel()

        assertEquals(
            "an active recording must turn the button into Stop",
            "Stop recording", field<Button>(activity, "recordBtn").text.toString()
        )
        RecordingStore.clearActive(app())
    }

    @Test
    fun pressingRecordWhileOneIsRunningAsksTheServiceToStop() {
        RecordingStore.setActive(app(), "take.mp4")
        val activity = screen()

        field<Button>(activity, "recordBtn").performClick()
        shadowOf(Looper.getMainLooper()).idle()

        val service = shadowOf(activity).nextStartedService
        assertNotNull("pressing Stop started nothing", service)
        assertEquals(ScreenRecordService.ACTION_STOP, service!!.action)
        assertEquals(
            "stopping must not open the consent prompt again",
            null, shadowOf(activity).nextStartedActivityForResult
        )
        RecordingStore.clearActive(app())
    }
}
