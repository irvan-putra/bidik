package com.vanipy.bidik

import android.Manifest
import android.app.Application
import android.content.Context
import android.graphics.Canvas
import android.graphics.Rect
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
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.mockito.Mockito.mock
import org.robolectric.annotation.Config
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowCameraCharacteristics

/**
 * The camera screen's own open path, driven off a phone.
 *
 * The device and the session are Robolectric's: `ShadowCameraManager.addCamera`
 * registers a camera and `openCamera` hands back a real `CameraDeviceImpl`
 * without the camera service, and the shadowed device configures a capture
 * session the same way. What is *not* Robolectric's is the surface the preview
 * draws on - a `SurfaceView` has none here, and its holder's `getSurface()`
 * returns null by construction - so [PreviewSurfaceView] hands the screen a
 * real `Surface` over a `SurfaceTexture` in its place. That substitution lives
 * in this test: the screen itself is unchanged.
 *
 * Every assertion here is about what the screen does - which camera it chose,
 * what it put in its status line, whether it kept the session - never about a
 * seam having been called.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TeleprompterCameraTest {

    /** A preview view whose holder hands the screen a real Surface. */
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
            override fun lockCanvas(): Canvas = throw UnsupportedOperationException()
            override fun lockCanvas(dirty: Rect?): Canvas = throw UnsupportedOperationException()
            override fun unlockCanvasAndPost(c: Canvas) {}
            override fun getSurfaceFrame(): Rect = Rect(0, 0, 720, 1280)
        }

        override fun getHolder(): SurfaceHolder = fake
    }

    private fun app(): Application = ApplicationProvider.getApplicationContext()

    private fun grantCamera() =
        shadowOf(app()).grantPermissions(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)

    private fun registerCamera(facing: Int, orientation: Int = 90, id: String = "0") {
        val manager = app().getSystemService(Context.CAMERA_SERVICE) as CameraManager
        val chars = ShadowCameraCharacteristics.newCameraCharacteristics()
        val shadowChars = Shadow.extract<ShadowCameraCharacteristics>(chars)
        shadowChars.set(CameraCharacteristics.SENSOR_ORIENTATION, orientation)
        shadowChars.set(CameraCharacteristics.LENS_FACING, facing)
        shadowOf(manager).addCamera(id, chars)
    }

    /**
     * A camera whose characteristics carry no facing at all.
     *
     * The screen asks the characteristic for LENS_FACING, which is absent on a
     * camera that does not say which way it points; the answer is null, and the
     * screen has to read that as neither front nor back.
     */
    private fun registerCameraWithoutFacing(orientation: Int = 90, id: String = "0") {
        val manager = app().getSystemService(Context.CAMERA_SERVICE) as CameraManager
        val chars = ShadowCameraCharacteristics.newCameraCharacteristics()
        Shadow.extract<ShadowCameraCharacteristics>(chars)
            .set(CameraCharacteristics.SENSOR_ORIENTATION, orientation)
        shadowOf(manager).addCamera(id, chars)
    }

    private fun <T> field(activity: TeleprompterActivity, name: String): T {
        val f = TeleprompterActivity::class.java.getDeclaredField(name)
        f.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        return f.get(activity) as T
    }

    /** Puts a real Surface behind the preview, the way a window would. */
    private fun withPreviewSurface(activity: TeleprompterActivity) {
        val surface = Surface(SurfaceTexture(0))
        field<Any>(activity, "previewView")
        val f = TeleprompterActivity::class.java.getDeclaredField("previewView")
        f.isAccessible = true
        f.set(activity, PreviewSurfaceView(activity, surface))
    }

    private fun build(): TeleprompterActivity =
        Robolectric.buildActivity(TeleprompterActivity::class.java).setup().get()

    /** Calls the screen's own openCamera and lets the camera thread run. */
    private fun open(activity: TeleprompterActivity) {
        val method = TeleprompterActivity::class.java.getDeclaredMethod("openCamera")
        method.isAccessible = true
        method.invoke(activity)
        shadowOf(Looper.getMainLooper()).idle()
        field<HandlerThread?>(activity, "cameraThread")?.let { shadowOf(it.looper).idle() }
    }

    private fun status(activity: TeleprompterActivity): String =
        field<TextView>(activity, "statusLine").text.toString()

    @Test
    fun theFrontCameraIsChosenOpenedAndPreviewed() {
        grantCamera()
        registerCamera(CameraCharacteristics.LENS_FACING_FRONT)
        val activity = build()
        withPreviewSurface(activity)

        open(activity)

        assertNotNull("the screen did not keep the device", field<CameraDevice?>(activity, "camera"))
        assertTrue("the front camera was not recognised", field<Boolean>(activity, "frontFacing"))
        assertEquals("the sensor's turn was not read", 90, field<Int>(activity, "sensorOrientation"))
        assertNotNull("no size was chosen", field<Any?>(activity, "chosen"))
        assertNotNull("the preview session was not configured", field<Any?>(activity, "session"))
        assertTrue("the screen complained: ${status(activity)}", status(activity).startsWith("ready"))
    }

    @Test
    fun theBackCameraIsUsedWhenThereIsNoFrontOne() {
        grantCamera()
        registerCamera(CameraCharacteristics.LENS_FACING_BACK, orientation = 270)
        val activity = build()
        withPreviewSurface(activity)

        open(activity)

        assertNotNull(field<CameraDevice?>(activity, "camera"))
        assertFalse("a back camera was called front", field<Boolean>(activity, "frontFacing"))
        assertEquals(270, field<Int>(activity, "sensorOrientation"))
    }

    @Test
    fun withoutThePermissionTheScreenSaysWhatItNeeds() {
        // No grant: the screen must say why there is no camera rather than
        // failing somewhere further down the open.
        val activity = build()
        withPreviewSurface(activity)

        open(activity)

        assertEquals("bidik needs the camera to record this clip", status(activity))
        assertNull(field<CameraDevice?>(activity, "camera"))
    }

    @Test
    fun aCameraThatFacesNeitherWayIsNotACameraForThisScreen() {
        // A camera whose lens faces neither the user nor away (an external one,
        // say) is not something this screen can record with: it must say so
        // rather than open something it cannot frame.
        grantCamera()
        registerCamera(CameraCharacteristics.LENS_FACING_EXTERNAL)
        val activity = build()
        withPreviewSurface(activity)

        open(activity)

        assertEquals("this phone reports no camera", status(activity))
        assertNull(field<CameraDevice?>(activity, "camera"))
    }

    @Test
    fun aCameraThatDoesNotSayWhichWayItFacesIsNotUsed() {
        grantCamera()
        registerCameraWithoutFacing()
        val activity = build()
        withPreviewSurface(activity)

        open(activity)

        assertNull("a camera with no facing was kept", field<CameraDevice?>(activity, "camera"))
        assertEquals("this phone reports no camera", status(activity))
    }

    /**
     * Coming back to the screen with the camera already open: nothing is opened
     * a second time.
     */
    /** Calls the screen's own onResume, which is protected. */
    private fun resume(activity: TeleprompterActivity) {
        val m = TeleprompterActivity::class.java.getDeclaredMethod("onResume")
        m.isAccessible = true
        m.invoke(activity)
    }

    @Test
    fun aResumeWithTheCameraOpenDoesNotOpenItAgain() {
        grantCamera()
        registerCamera(CameraCharacteristics.LENS_FACING_FRONT)
        val activity = build()
        withPreviewSurface(activity)
        open(activity)
        val first = field<CameraDevice?>(activity, "camera")
        assertNotNull("the camera was not opened", first)

        resume(activity)
        shadowOf(Looper.getMainLooper()).idle()

        assertSame("the camera was opened a second time on resume", first,
            field<CameraDevice?>(activity, "camera"))
    }

    /**
     * Coming back with a usable preview and no camera open: the camera is
     * opened, which is what makes the preview live again.
     */
    /**
     * Coming back with no camera and no usable preview: there is nothing to
     * open a camera for, so none is opened.
     */
    @Test
    fun aResumeWithNoUsablePreviewOpensNoCamera() {
        grantCamera()
        registerCamera(CameraCharacteristics.LENS_FACING_FRONT)
        val activity = build()

        resume(activity)
        shadowOf(Looper.getMainLooper()).idle()

        assertNull("a resume with no usable preview opened a camera",
            field<CameraDevice?>(activity, "camera"))
    }

    /**
     * A resume with a camera already in hand: the screen keeps it and opens
     * nothing. The camera is set directly so the state is certain - the open
     * path delivers its device on a thread the test cannot always see end of.
     */
    @Test
    fun aResumeWithACameraInHandKeepsIt() {
        grantCamera()
        val activity = build()
        withPreviewSurface(activity)
        val device = mock(CameraDevice::class.java)
        val f = TeleprompterActivity::class.java.getDeclaredField("camera")
        f.isAccessible = true
        f.set(activity, device)

        resume(activity)
        shadowOf(Looper.getMainLooper()).idle()

        assertSame("the camera in hand was replaced on resume", device,
            field<CameraDevice?>(activity, "camera"))
    }

    /**
     * A preview that exists but is not valid yet - the state between the view
     * being laid out and its surface being created. Nothing is opened for it.
     */
    @Test
    fun aResumeWithASurfaceThatIsNotValidOpensNoCamera() {
        grantCamera()
        registerCamera(CameraCharacteristics.LENS_FACING_FRONT)
        val activity = build()
        val f = TeleprompterActivity::class.java.getDeclaredField("previewView")
        f.isAccessible = true
        val released = Surface(SurfaceTexture(0)).apply { release() }
        f.set(activity, PreviewSurfaceView(activity, released))

        resume(activity)
        shadowOf(Looper.getMainLooper()).idle()

        assertNull("a resume opened a camera for a surface that is not valid",
            field<CameraDevice?>(activity, "camera"))
    }

    @Test
    fun aResumeWithNoCameraOpensOne() {
        grantCamera()
        registerCamera(CameraCharacteristics.LENS_FACING_FRONT)
        val activity = build()
        withPreviewSurface(activity)

        resume(activity)
        shadowOf(Looper.getMainLooper()).idle()
        field<HandlerThread?>(activity, "cameraThread")?.let { shadowOf(it.looper).idle() }

        assertNotNull("a resume with a usable preview opened no camera",
            field<CameraDevice?>(activity, "camera"))
    }

    @Test
    fun aPhoneThatReportsNoCameraIsSaidOutLoud() {
        grantCamera()
        val activity = build()
        withPreviewSurface(activity)

        open(activity)

        assertEquals("this phone reports no camera", status(activity))
        assertNull(field<CameraDevice?>(activity, "camera"))
    }

    @Test
    fun aCameraTakenByAnotherAppSaysSoAndIsDropped() {
        grantCamera()
        registerCamera(CameraCharacteristics.LENS_FACING_FRONT)
        val activity = build()
        withPreviewSurface(activity)
        open(activity)
        val device = field<CameraDevice>(activity, "camera")

        field<CameraDevice.StateCallback>(activity, "deviceCallback").onDisconnected(device)
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals("the camera was taken by another app", status(activity))
        assertNull("a closed device was kept", field<CameraDevice?>(activity, "camera"))
    }

    @Test
    fun aCameraThatStopsSaysSoAndIsDropped() {
        grantCamera()
        registerCamera(CameraCharacteristics.LENS_FACING_FRONT)
        val activity = build()
        withPreviewSurface(activity)
        open(activity)
        val device = field<CameraDevice>(activity, "camera")

        field<CameraDevice.StateCallback>(activity, "deviceCallback").onError(device, 2)
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals("the camera stopped; open this screen again", status(activity))
        assertNull(field<CameraDevice?>(activity, "camera"))
    }

    @Test
    fun closingLetsGoOfTheDeviceTheSessionAndTheThread() {
        grantCamera()
        registerCamera(CameraCharacteristics.LENS_FACING_FRONT)
        val activity = build()
        withPreviewSurface(activity)
        open(activity)
        assertNotNull(field<Any?>(activity, "session"))

        val close = TeleprompterActivity::class.java.getDeclaredMethod("closeCamera")
        close.isAccessible = true
        close.invoke(activity)

        assertNull("the session outlived the close", field<Any?>(activity, "session"))
        assertNull("the device outlived the close", field<CameraDevice?>(activity, "camera"))
        assertNull("the camera thread outlived the close", field<Any?>(activity, "cameraThread"))
        assertNull(field<Any?>(activity, "cameraHandler"))
    }

    @Test
    fun recordingWithoutACameraSaysItIsNotReady() {
        grantCamera()
        val activity = build()

        val start = TeleprompterActivity::class.java.getDeclaredMethod("startRecording")
        start.isAccessible = true
        start.invoke(activity)

        assertEquals("the camera is not ready yet", status(activity))
    }
}
