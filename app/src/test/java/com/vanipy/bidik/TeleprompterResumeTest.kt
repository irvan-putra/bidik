package com.vanipy.bidik

import android.view.View
import android.widget.Button
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner

/**
 * What the teleprompter screen does when it comes back to the front, and when
 * it leaves.
 *
 * Coming back, it reads the microphone state again, reopens the camera if the
 * preview surface is ready and there is no camera, and sets the record buttons
 * to match whether a clip is running. Leaving, it ends a clip the preview can
 * no longer feed and stops the idle meter. The button visibility had never been
 * set by anything a test could see, and neither had the camera guard.
 */
@RunWith(RobolectricTestRunner::class)
class TeleprompterResumeTest {

    private fun <T> field(activity: TeleprompterActivity, name: String): T {
        val f = TeleprompterActivity::class.java.getDeclaredField(name)
        f.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        return f.get(activity) as T
    }

    private fun <T> setField(activity: TeleprompterActivity, name: String, value: T) {
        val f = TeleprompterActivity::class.java.getDeclaredField(name)
        f.isAccessible = true
        f.set(activity, value)
    }

    @Test
    fun theRecordButtonsFollowWhetherAClipIsRunning() {
        val controller = Robolectric.buildActivity(TeleprompterActivity::class.java).setup()
        val activity = controller.get()
        val start = field<Button>(activity, "startBtn")
        val stop = field<Button>(activity, "stopBtn")

        controller.pause().resume()

        assertEquals("nothing is recording, so Start is offered", View.VISIBLE, start.visibility)
        assertEquals("nothing is recording, so Stop is hidden", View.GONE, stop.visibility)

        setField(activity, "recording", true)
        controller.pause().resume()

        assertEquals("a clip is running, so Start is hidden", View.GONE, start.visibility)
        assertEquals("a clip is running, so Stop is offered", View.VISIBLE, stop.visibility)
    }

    @Test
    fun comingBackWithoutAPreviewSurfaceDoesNotOpenTheCamera() {
        val controller = Robolectric.buildActivity(TeleprompterActivity::class.java).setup()
        val activity = controller.get()
        var askedForIds = false
        activity.cameraIds = { askedForIds = true; emptyArray() }

        controller.pause().resume()

        assertTrue(
            "the camera must not be opened while the preview has no surface to fill",
            !askedForIds
        )
    }
}
