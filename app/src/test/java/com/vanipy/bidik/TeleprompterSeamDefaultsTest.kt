package com.vanipy.bidik

import android.content.Context
import android.hardware.camera2.CameraManager
import android.media.MediaRecorder
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner

/**
 * What each seam on this screen is wired to before a test replaces it.
 *
 * The seams exist so a JVM can drive the screen, which makes their defaults
 * part of the screen's behaviour: the measurement must reach the probe, the
 * camera list must come from the system service, the session must start on the
 * device's own call, the recorder seam must build a recorder, and a screen that
 * has not opened a camera must have nothing to close.
 */
@RunWith(RobolectricTestRunner::class)
class TeleprompterSeamDefaultsTest {

    private fun screen(): TeleprompterActivity =
        Robolectric.buildActivity(TeleprompterActivity::class.java).setup().get()

    @Test(timeout = 20_000)
    fun theMeasurementSeamReachesTheProbe() {
        val peak = screen().measureMic(
            MediaRecorder.AudioSource.MIC, 10, MicProbe.SAMPLE_RATE
        )

        assertFalse(
            "the measurement seam did not reach a probe reading the JVM's silence: $peak",
            MicProbe.hasSignal(peak)
        )
    }

    @Test(timeout = 20_000)
    fun theStreamSeamReachesTheProbe() {
        val peak = screen().streamMic(
            MediaRecorder.AudioSource.MIC, 10, MicProbe.SAMPLE_RATE
        ) { }

        assertFalse(
            "the stream seam did not reach a probe reading the JVM's silence: $peak",
            MicProbe.hasSignal(peak)
        )
    }

    @Test(timeout = 20_000)
    fun theCameraListSeamReachesTheService() {
        val activity = screen()
        val manager = activity.getSystemService(Context.CAMERA_SERVICE) as CameraManager

        assertNotNull(
            "the camera list seam did not reach the service",
            activity.cameraIds(manager)
        )
    }

    @Test
    fun theSessionSeamStartsWiredToTheDeviceCall() {
        assertNotNull("the session seam had no device call behind it", screen().openSession)
    }

    @Test
    fun theRecorderSeamBuildsARecorder() {
        assertNotNull("the recorder seam built nothing", screen().newRecorder())
    }

    @Test
    fun theCloseSeamStartsEmpty() {
        assertNull(
            "a screen that has not opened a camera had a close to run",
            screen().deviceClose
        )
    }
}
