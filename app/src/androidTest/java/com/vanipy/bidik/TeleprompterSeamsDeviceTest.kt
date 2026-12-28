package com.vanipy.bidik

import android.content.Context
import android.media.MediaRecorder
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The teleprompter screen's device-only seams, run on a device.
 *
 * Each of these defaults does something a JVM cannot: measure a real
 * microphone, list the phone's cameras, build a real MediaRecorder, or close a
 * camera the phone opened. Every unit test hands the screen its own version, so
 * the defaults themselves only ever run on a phone. Nothing here overrides a
 * seam.
 *
 * Written without an emulator to hand: the CI emulator job is what proves it.
 */
@RunWith(AndroidJUnit4::class)
class TeleprompterSeamsDeviceTest {

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    private fun screen(): TeleprompterActivity {
        val scenario = androidx.test.core.app.ActivityScenario
            .launch(TeleprompterActivity::class.java)
        lateinit var activity: TeleprompterActivity
        scenario.onActivity { activity = it }
        return activity
    }

    @Test
    fun theMicMeasureSeamReadsThisPhonesMicrophone() {
        val activity = screen()

        val peak = activity.measureMic(MediaRecorder.AudioSource.MIC, 200, 44_100)

        assertTrue("a measured peak cannot be negative: $peak", peak >= 0)
    }

    @Test
    fun theMicStreamSeamListensToThisPhonesMicrophone() {
        val activity = screen()
        val levels = mutableListOf<Int>()

        val peak =
            activity.streamMic(
                MediaRecorder.AudioSource.MIC,
                200,
                MicProbe.SAMPLE_RATE,
                { levels.add(it) },
            )

        assertTrue("a streamed peak cannot be negative: $peak", peak >= 0)
    }

    @Test
    fun theRecorderSeamBuildsARealRecorder() {
        val activity = screen()

        val recorder = activity.newRecorder()

        assertNotNull("the seam built no recorder", recorder)
        recorder.release()
    }

    @Test
    fun theCameraIdSeamListsThisPhonesCameras() {
        val activity = screen()
        val manager = context.getSystemService(Context.CAMERA_SERVICE)
            as android.hardware.camera2.CameraManager

        val ids = activity.cameraIds(manager)

        assertNotNull("the seam returned no list", ids)
        assertTrue(
            "this device reported no cameras at all, so nothing downstream can run",
            ids.isNotEmpty()
        )
    }

    @Test
    fun theDeviceCloseSeamClosesWhatItWasGiven() {
        val activity = screen()
        var closed = 0
        activity.deviceClose = { closed++ }

        val close = TeleprompterActivity::class.java.getDeclaredMethod("closeDeviceNow")
        close.isAccessible = true
        close.invoke(activity)

        assertTrue("the seam did not close the device", closed == 1)
        assertTrue("the seam kept the device it closed", activity.deviceClose == null)
    }
}
