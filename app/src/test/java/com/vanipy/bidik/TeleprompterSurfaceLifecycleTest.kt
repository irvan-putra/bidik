package com.vanipy.bidik

import android.Manifest
import android.app.Application
import android.content.Context
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.os.HandlerThread
import android.os.Looper
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowCameraCharacteristics

/**
 * The two things the screen does when the preview surface comes and goes.
 *
 * `onCreate` registers a `SurfaceHolder.Callback` on the preview: when the
 * surface appears it opens the camera if it has none, and when the surface
 * goes away it finishes the clip and lets the camera go - the window can
 * disappear while a clip is recording, and losing the file with it would be
 * the worst outcome. The callback is the screen's own; the tests take it from
 * the holder the screen registered it on and call it the way a window does.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TeleprompterSurfaceLifecycleTest {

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

    private fun status(activity: TeleprompterActivity): String =
        field<TextView>(activity, "statusLine").text.toString()

    /** The screen's own callback, taken from the holder it registered it on. */
    private fun callback(activity: TeleprompterActivity): SurfaceHolder.Callback {
        val preview = field<SurfaceView>(activity, "previewView")
        val holder = shadowOf(preview).fakeSurfaceHolder
        return holder.callbacks.first()
    }

    private fun registerCamera() {
        val manager = app().getSystemService(Context.CAMERA_SERVICE) as CameraManager
        val chars = ShadowCameraCharacteristics.newCameraCharacteristics()
        val shadowChars = Shadow.extract<ShadowCameraCharacteristics>(chars)
        shadowChars.set(CameraCharacteristics.SENSOR_ORIENTATION, 90)
        shadowChars.set(CameraCharacteristics.LENS_FACING, CameraCharacteristics.LENS_FACING_FRONT)
        shadowOf(manager).addCamera("0", chars)
    }

    private fun idle(activity: TeleprompterActivity) {
        shadowOf(Looper.getMainLooper()).idle()
        field<HandlerThread?>(activity, "cameraThread")?.let { shadowOf(it.looper).idle() }
        shadowOf(Looper.getMainLooper()).idle()
    }

    @Test
    fun theSurfaceAppearingOpensTheCamera() {
        shadowOf(app()).grantPermissions(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)
        registerCamera()
        val activity = Robolectric.buildActivity(TeleprompterActivity::class.java).setup().get()
        val holder = field<SurfaceView>(activity, "previewView").holder

        callback(activity).surfaceCreated(holder)
        idle(activity)

        assertNotNull("the surface appeared and the camera stayed shut",
            field<CameraDevice?>(activity, "camera"))
    }

    @Test
    fun aSurfaceChangeIsIgnored() {
        val activity = Robolectric.buildActivity(TeleprompterActivity::class.java).setup().get()
        val holder = field<SurfaceView>(activity, "previewView").holder
        val before = status(activity)

        // The screen has nothing to do when the surface only changes shape.
        callback(activity).surfaceChanged(holder, 0, 720, 1280)

        assertEquals("a surface change disturbed the screen", before, status(activity))
        assertNull(field<CameraDevice?>(activity, "camera"))
    }

    @Test
    fun theSurfaceGoingAwayFinishesTheClipAndLetsTheCameraGo() {
        shadowOf(app()).grantPermissions(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)
        registerCamera()
        val activity = Robolectric.buildActivity(TeleprompterActivity::class.java).setup().get()
        val holder = field<SurfaceView>(activity, "previewView").holder
        // A clip in progress when the window goes: the file has to be dealt
        // with rather than left half-written with no surface to record on.
        setField(activity, "recording", true)
        setField(activity, "recorder", null)
        setField(activity, "output", null)

        callback(activity).surfaceDestroyed(holder)

        assertFalse("the clip was left running with no surface", field<Boolean>(activity, "recording"))
        assertNull("the camera outlived the preview surface", field<CameraDevice?>(activity, "camera"))
    }
}
