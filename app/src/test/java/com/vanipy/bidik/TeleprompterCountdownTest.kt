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
import org.robolectric.annotation.Config
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowCameraCharacteristics
import java.time.Duration

/**
 * The three seconds before a clip, and the two ways the camera declines to
 * preview at all.
 *
 * `beginCountdown` is the screen's own path from the Start button to
 * `startRecording`: it hides the editing field, counts 3-2-1 over the
 * preview and then starts the clip. All of that runs off a phone once the
 * camera is open, which [TeleprompterRecordingTest]'s setup already proves,
 * so these tests reuse it and let Robolectric's clock carry the countdown.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TeleprompterCountdownTest {

    /**
     * The preview as a test can have it. On a phone this view is a real
     * SurfaceView whose surface appears once the window is laid out and takes
     * its size from `holder.setFixedSize` in `applyPreviewShape`; here the
     * holder returns the surface the test was given, which is a real
     * `Surface(SurfaceTexture(0))` with no window behind it. Every arm these
     * tests cover is the screen's own decision about that surface - whether
     * it has one, whether it is valid - not a claim about how a phone
     * composes the preview.
     */
    private class PreviewSurfaceView(ctx: Context, private val real: Surface?) : SurfaceView(ctx) {
        private val fake = object : SurfaceHolder {
            override fun getSurface(): Surface? = real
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

    private fun screen(surface: Surface?): TeleprompterActivity {
        val activity = Robolectric.buildActivity(TeleprompterActivity::class.java).setup().get()
        setField(activity, "previewView", PreviewSurfaceView(activity, surface))
        return activity
    }

    private fun withACamera(): TeleprompterActivity {
        shadowOf(app()).grantPermissions(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)
        registerCamera()
        val activity = screen(Surface(SurfaceTexture(0)))
        val open = TeleprompterActivity::class.java.getDeclaredMethod("openCamera")
        open.isAccessible = true
        open.invoke(activity)
        idle(activity)
        return activity
    }

    private fun beginCountdown(activity: TeleprompterActivity) {
        val m = TeleprompterActivity::class.java.getDeclaredMethod("beginCountdown")
        m.isAccessible = true
        m.invoke(activity)
    }

    @Test
    fun theCountdownRunsDownAndThenRecords() {
        val activity = withACamera()
        assertNotNull("the camera did not open", field<Any?>(activity, "session"))

        beginCountdown(activity)
        assertTrue("the countdown did not start", field<Boolean>(activity, "counting"))

        // One second at a time, and stop stepping the moment the clip starts.
        // A single four-second idle used to do this, and how many timer posts
        // landed inside that window depended on where the clock fell: one run
        // covered the tape's own re-post and the next did not, which moved the
        // coverage record by three instructions. Stepping in fixed seconds and
        // stopping on the handover makes the count the test's decision.
        repeat(TeleprompterScript.COUNTDOWN_SECONDS + 1) {
            if (field<Boolean>(activity, "recording")) return@repeat
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1))
            idle(activity)
        }

        assertFalse("the screen is still counting", field<Boolean>(activity, "counting"))
        assertTrue("the clip never started", field<Boolean>(activity, "recording"))
        assertNotNull(field<Any?>(activity, "recorder"))
        // End it here rather than letting the tape run on the clock, so the
        // number of ticker posts this test causes is fixed.
        val stop = TeleprompterActivity::class.java.getDeclaredMethod("stopRecording")
        stop.isAccessible = true
        stop.invoke(activity)
    }

    @Test
    fun aCountdownWillNotStartOnTopOfARecording() {
        val activity = withACamera()
        setField(activity, "recording", true)
        val before = status(activity)

        beginCountdown(activity)

        assertFalse("a countdown started during a clip", field<Boolean>(activity, "counting"))
        assertEquals("the screen was disturbed during a clip", before, status(activity))
    }

    @Test
    fun aCountdownWaitsForTheMicrophoneTest() {
        val activity = withACamera()
        val micTest = Thread { Thread.sleep(5_000) }
        micTest.start()
        setField(activity, "micTestThread", micTest)
        try {
            beginCountdown(activity)
            assertEquals("wait for the microphone test to finish", status(activity))
            assertFalse(field<Boolean>(activity, "counting"))
        } finally {
            micTest.interrupt()
        }
    }

    @Test
    fun aCountdownWithoutTheCameraPermissionSaysWhatItNeeds() {
        // No grant: the countdown must stop before it starts counting rather
        // than counting down to a recording that cannot happen.
        val activity = screen(Surface(SurfaceTexture(0)))

        beginCountdown(activity)

        assertEquals("bidik needs the camera to record this clip", status(activity))
        // A refused countdown must not leave the screen saying it is counting.
        assertFalse("the screen was left counting after a refusal",
            field<Boolean>(activity, "counting"))
        assertTrue("the Start button was disabled for a clip that never started",
            field<android.view.View>(activity, "startBtn").isEnabled)
    }

    @Test
    fun aDeviceClosedUnderThePreviewIsNotACrash() {
        val activity = withACamera()
        val device = field<CameraDevice?>(activity, "camera")
        assertNotNull(device)
        // A camera taken by another app closes under the preview. The screen
        // then builds a request on a device that is gone: that throws, and the
        // catch must keep it in the diagnostics rather than let it reach the
        // camera thread. On a phone this is the same path as the "taken by
        // another app" callback, which is why it is worth driving.
        val close = TeleprompterActivity::class.java.getDeclaredMethod("closeCamera")
        close.isAccessible = true
        close.invoke(activity)
        val before = status(activity)

        val preview = TeleprompterActivity::class.java.getDeclaredMethod(
            "startPreview", CameraDevice::class.java
        )
        preview.isAccessible = true
        preview.invoke(activity, device)
        idle(activity)

        assertEquals("a dead device changed what the screen says", before, status(activity))
        assertFalse("a dead device started a clip", field<Boolean>(activity, "recording"))
    }

    @Test
    fun aCameraFailureIsWrittenToTheDiagnostics() {
        // The catch that calls this runs only when the camera service refuses
        // a request, which neither the shadowed device nor the shadowed
        // session will do: a closed device and a released surface were both
        // tried and neither makes the request throw. So the body is a function
        // of its own and this proves it, rather than a test pretending to
        // reach the catch.
        val log = java.io.File(app().filesDir, "logs/events.log")
        val before = if (log.exists()) log.readText() else ""

        logCameraFailure(app(), IllegalStateException("the camera refused"))

        assertTrue("the failure was not written", log.exists())
        val after = log.readText()
        assertTrue("nothing was added to the diagnostics", after.length > before.length)
        assertTrue("the entry does not name the camera: ${after.takeLast(200)}", after.contains("camera"))
    }

    @Test
    fun openingTwiceKeepsTheCameraItAlreadyHas() {
        val activity = withACamera()
        val first = field<CameraDevice?>(activity, "camera")
        assertNotNull(first)

        val open = TeleprompterActivity::class.java.getDeclaredMethod("openCamera")
        open.isAccessible = true
        open.invoke(activity)
        idle(activity)

        assertSame("a second open replaced the camera", first, field<CameraDevice?>(activity, "camera"))
    }

    @Test
    fun aPreviewWithNoSurfaceIsNotConfigured() {
        // The holder hands back nothing, which is what a SurfaceView does
        // under Robolectric and what a real window can do before it is ready.
        shadowOf(app()).grantPermissions(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)
        registerCamera()
        val activity = screen(null)

        val open = TeleprompterActivity::class.java.getDeclaredMethod("openCamera")
        open.isAccessible = true
        open.invoke(activity)
        idle(activity)

        assertNotNull("the camera still opens", field<CameraDevice?>(activity, "camera"))
        assertNull("a session was configured with no surface", field<Any?>(activity, "session"))
    }
}
