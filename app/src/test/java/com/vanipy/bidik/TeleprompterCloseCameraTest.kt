package com.vanipy.bidik

import android.app.Application
import android.hardware.camera2.CameraCharacteristics
import android.os.HandlerThread
import android.os.Looper
import android.view.Surface
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowCameraCharacteristics

/**
 * Closing a camera that will not close.
 *
 * Both closes are things a phone can refuse and a JVM's shadow will not, so each
 * is reached through the seam the screen already had for the session and the new
 * one for the device. What matters is that the screen lets go of everything
 * anyway, so a second visit to the screen does not inherit a dead camera.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TeleprompterCloseCameraTest {

    private fun app(): Application = ApplicationProvider.getApplicationContext()

    private fun <T> field(activity: TeleprompterActivity, name: String): T {
        val f = TeleprompterActivity::class.java.getDeclaredField(name)
        f.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        return f.get(activity) as T
    }

    private fun setField(activity: TeleprompterActivity, name: String, value: Any?) {
        val f = TeleprompterActivity::class.java.getDeclaredField(name)
        f.isAccessible = true
        f.set(activity, value)
    }

    private fun call(activity: TeleprompterActivity, name: String) {
        val m = TeleprompterActivity::class.java.getDeclaredMethod(name)
        m.isAccessible = true
        m.invoke(activity)
    }

    private class StuckHandle : TeleprompterActivity.SessionHandle {
        override fun repeatingRequest(template: Int, targets: List<Surface>) = Unit

        override fun close() {
            throw IllegalStateException("the session is already closed")
        }
    }

    private fun addCamera() {
        val manager = app().getSystemService(android.content.Context.CAMERA_SERVICE)
            as android.hardware.camera2.CameraManager
        val chars = ShadowCameraCharacteristics.newCameraCharacteristics()
        val shadow = org.robolectric.shadow.api.Shadow
            .extract<ShadowCameraCharacteristics>(chars)
        shadow.set(CameraCharacteristics.SENSOR_ORIENTATION, 90)
        shadow.set(CameraCharacteristics.LENS_FACING, CameraCharacteristics.LENS_FACING_FRONT)
        shadowOf(manager).addCamera("0", chars)
    }

    @Test
    fun aCameraThatWillNotCloseStillLetsTheScreenGo() {
        addCamera()
        val activity = Robolectric.buildActivity(TeleprompterActivity::class.java).setup().get()
        setField(activity, "deviceClose", { throw IllegalStateException("the camera is already gone") })

        call(activity, "closeCamera")

        assertNull("the screen kept the camera device", field<Any?>(activity, "camera"))
        assertNull("the screen kept the camera thread",
            field<HandlerThread?>(activity, "cameraThread"))
    }

    @Test
    fun aSessionThatWillNotCloseStillLetsTheScreenGo() {
        addCamera()
        val activity = Robolectric.buildActivity(TeleprompterActivity::class.java).setup().get()
        setField(activity, "session", StuckHandle())

        call(activity, "closeCamera")

        assertNull("the screen kept a session that will not close",
            field<Any?>(activity, "session"))
        assertNull("the screen kept the camera device", field<Any?>(activity, "camera"))
        assertNull("the screen kept the camera thread",
            field<HandlerThread?>(activity, "cameraThread"))
    }
}
