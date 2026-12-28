package com.vanipy.bidik

import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraDevice
import android.view.Surface
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.doAnswer
import org.mockito.Mockito.mock
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The session the camera takes and then refuses.
 *
 * A shadowed camera device configures every session it is asked for, so the arm
 * that tells the person the camera would not start can only be reached with a
 * device that refuses. `CameraDevice`'s constructor is package-private, so it
 * cannot be subclassed from here: it is mocked.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TeleprompterSessionRefusalTest {

    private class RecordingEvents : TeleprompterActivity.SessionEvents {
        var ready = false
        var failed = false

        override fun onReady(handle: TeleprompterActivity.SessionHandle) {
            ready = true
        }

        override fun onFailed() {
            failed = true
        }
    }

    /** The session the camera hands back when it refuses: the callback needs one. */
    private fun refuse(callback: CameraCaptureSession.StateCallback) {
        callback.onConfigureFailed(mock(CameraCaptureSession::class.java))
    }

    @Test
    fun aSessionTheCameraRefusesIsReportedAsFailed() {
        val activity = Robolectric.buildActivity(TeleprompterActivity::class.java).setup().get()
        val events = RecordingEvents()
        val device = mock(CameraDevice::class.java)
        doAnswer { invocation ->
            refuse(invocation.getArgument(1))
            null
        }.`when`(device).createCaptureSession(any(), any(), any())

        activity.openSession(device, emptyList<Surface>(), events, null)

        assertTrue("a refused session was not reported", events.failed)
        assertTrue("a refused session was reported as ready", !events.ready)
    }
}
