package com.vanipy.bidik

import android.Manifest
import android.app.Application
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.content.Context
import android.os.HandlerThread
import android.os.Looper
import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowCameraCharacteristics

/**
 * A window can hand the preview surface back while the camera is already
 * open - the screen is redrawn, the surface is recreated, the camera never
 * went anywhere. The screen's callback opens a camera only when it has none,
 * so a second appearance must leave the one it has exactly as it was.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TeleprompterSurfaceReentryTest {

    private fun app(): Application = ApplicationProvider.getApplicationContext()

    private fun <T> field(activity: TeleprompterActivity, name: String): T {
        val f = TeleprompterActivity::class.java.getDeclaredField(name)
        f.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        return f.get(activity) as T
    }

    private fun callback(activity: TeleprompterActivity): SurfaceHolder.Callback {
        val preview = field<SurfaceView>(activity, "previewView")
        return shadowOf(preview).fakeSurfaceHolder.callbacks.first()
    }

    private fun registerCamera() {
        val manager = app().getSystemService(Context.CAMERA_SERVICE) as CameraManager
        val chars = ShadowCameraCharacteristics.newCameraCharacteristics()
        val shadowChars = Shadow.extract<ShadowCameraCharacteristics>(chars)
        shadowChars.set(CameraCharacteristics.SENSOR_ORIENTATION, 90)
        shadowChars.set(CameraCharacteristics.LENS_FACING, CameraCharacteristics.LENS_FACING_BACK)
        shadowOf(manager).addCamera("0", chars)
    }

    private fun idle(activity: TeleprompterActivity) {
        shadowOf(Looper.getMainLooper()).idle()
        field<HandlerThread?>(activity, "cameraThread")?.let { shadowOf(it.looper).idle() }
        shadowOf(Looper.getMainLooper()).idle()
    }

    @Test
    fun aSecondSurfaceAppearanceLeavesTheOpenCameraAlone() {
        shadowOf(app()).grantPermissions(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)
        registerCamera()
        val activity = Robolectric.buildActivity(TeleprompterActivity::class.java).setup().get()
        val holder = field<SurfaceView>(activity, "previewView").holder

        callback(activity).surfaceCreated(holder)
        idle(activity)
        val first = field<CameraDevice?>(activity, "camera")
        assertNotNull("the first surface appearance did not open a camera", first)

        // The window is redrawn: the surface appears again on the same holder.
        callback(activity).surfaceCreated(holder)
        idle(activity)

        assertSame("a second surface appearance replaced the camera that was already open",
            first, field<CameraDevice?>(activity, "camera"))
    }
}
