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
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowCameraCharacteristics

/**
 * What the screen does when the app leaves it: the camera is let go, a clip in
 * progress is finished rather than lost, and coming back reopens the camera.
 *
 * These are the arms a user reaches by pressing home or by coming back, and
 * they run on a real phone every time. The camera is Robolectric's; the
 * preview surface is the test's, as in the other camera tests here.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TeleprompterLifecycleTest {

    private class PreviewSurfaceView(ctx: Context, private val real: Surface) : SurfaceView(ctx) {
        private val fake = object : SurfaceHolder {
            override fun getSurface(): Surface = real
            override fun addCallback(cb: SurfaceHolder.Callback) {}
            override fun removeCallback(cb: SurfaceHolder.Callback) {}
            override fun isCreating(): Boolean = false
            override fun setType(t: Int) {}
            override fun setFixedSize(w: Int, h: Int) {}
            override fun setSizeFromLayout() {}
            override fun setFormat(f: Int) {}
            override fun setKeepScreenOn(b: Boolean) {}
            override fun lockCanvas(): android.graphics.Canvas = throw UnsupportedOperationException()
            override fun lockCanvas(dirty: android.graphics.Rect?): android.graphics.Canvas =
                throw UnsupportedOperationException()
            override fun unlockCanvasAndPost(c: android.graphics.Canvas) {}
            override fun getSurfaceFrame(): android.graphics.Rect = android.graphics.Rect(0, 0, 720, 1280)
        }

        override fun getHolder(): SurfaceHolder = fake
    }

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

    private fun idle(activity: TeleprompterActivity) {
        shadowOf(Looper.getMainLooper()).idle()
        field<HandlerThread?>(activity, "cameraThread")?.let { shadowOf(it.looper).idle() }
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun registerCamera() {
        val manager = app().getSystemService(Context.CAMERA_SERVICE) as CameraManager
        val chars = ShadowCameraCharacteristics.newCameraCharacteristics()
        val shadowChars = Shadow.extract<ShadowCameraCharacteristics>(chars)
        shadowChars.set(CameraCharacteristics.SENSOR_ORIENTATION, 90)
        shadowChars.set(CameraCharacteristics.LENS_FACING, CameraCharacteristics.LENS_FACING_FRONT)
        shadowOf(manager).addCamera("0", chars)
    }

    private fun screen(): TeleprompterActivity {
        shadowOf(app()).grantPermissions(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)
        registerCamera()
        val activity = Robolectric.buildActivity(TeleprompterActivity::class.java).setup().get()
        setField(activity, "previewView", PreviewSurfaceView(activity, Surface(SurfaceTexture(0))))
        return activity
    }

    /** The lifecycle methods are protected; a test reaches them by name. */
    private fun call(activity: TeleprompterActivity, name: String) {
        val m = TeleprompterActivity::class.java.getDeclaredMethod(name)
        m.isAccessible = true
        m.invoke(activity)
    }

    private fun open(activity: TeleprompterActivity) {
        val m = TeleprompterActivity::class.java.getDeclaredMethod("openCamera")
        m.isAccessible = true
        m.invoke(activity)
        idle(activity)
    }

    @Test
    fun leavingTheScreenLetsTheCameraGo() {
        val activity = screen()
        open(activity)
        assertNotNull(field<CameraDevice?>(activity, "camera"))

        call(activity, "onStop")

        assertNull("the camera outlived the screen", field<CameraDevice?>(activity, "camera"))
        assertNull("the camera thread outlived the screen", field<Any?>(activity, "cameraThread"))
    }

    @Test
    fun leavingMidClipEndsTheClipRatherThanLosingIt() {
        val activity = screen()
        open(activity)
        setField(activity, "recording", true)
        setField(activity, "recorder", null)
        setField(activity, "output", null)

        call(activity, "onStop")

        assertFalse("a clip was left running with the screen gone", field<Boolean>(activity, "recording"))
        assertNull(field<CameraDevice?>(activity, "camera"))
    }

    @Test
    fun comingBackReopensTheCamera() {
        val activity = screen()
        open(activity)
        val m = TeleprompterActivity::class.java.getDeclaredMethod("closeCamera")
        m.isAccessible = true
        m.invoke(activity)
        assertNull(field<CameraDevice?>(activity, "camera"))

        call(activity, "onResume")
        idle(activity)

        assertNotNull("coming back left the camera shut", field<CameraDevice?>(activity, "camera"))
    }

    @Test
    fun destroyingTheScreenStopsTheMeter() {
        val activity = screen()
        val start = TeleprompterActivity::class.java.getDeclaredMethod("startIdleMeter")
        start.isAccessible = true
        start.invoke(activity)
        assertTrue(activity.isMeterRunningForTest)

        call(activity, "onDestroy")

        assertFalse("the meter kept reading after the screen was destroyed",
            activity.isMeterRunningForTest)
    }

    @Test
    fun theVideoOrientationFollowsTheSensorAndTheLens() {
        val activity = screen()
        setField(activity, "sensorOrientation", 90)
        setField(activity, "frontFacing", true)
        val m = TeleprompterActivity::class.java.getDeclaredMethod("orientationHint")
        m.isAccessible = true

        val front = m.invoke(activity) as Int
        setField(activity, "frontFacing", false)
        val back = m.invoke(activity) as Int

        // The arithmetic is TeleprompterScript's and is proven there; this is
        // the screen handing its own numbers over.
        assertEquals(
            TeleprompterScript.orientationHintDegrees(90, 0, true),
            front
        )
        assertEquals(
            TeleprompterScript.orientationHintDegrees(90, 0, false),
            back
        )
    }
}
