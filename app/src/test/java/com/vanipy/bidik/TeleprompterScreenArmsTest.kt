package com.vanipy.bidik

import android.Manifest
import android.app.Application
import android.content.Context
import android.graphics.Canvas
import android.graphics.Rect
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.os.HandlerThread
import android.os.Looper
import android.view.MotionEvent
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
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
import java.io.File

/**
 * The arms of the camera screen that the other camera tests do not reach: the
 * permission dialog's answer, the Set button in the clip-length dialog, a touch
 * the screen has no meaning for, a preview whose surface is not usable yet, and
 * a clip that ends with frames on disk.
 *
 * Each of these is a path a phone takes. The permission answer arrives from
 * Android's own dialog, so it is delivered here through the activity result
 * registry the screen registered with, which is the same route the system uses.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TeleprompterScreenArmsTest {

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

    /**
     * Runs the work the camera and the screen have queued: this thread's, then
     * the camera thread's, then this one again for what that posted back.
     *
     * The camera opens on its own thread, so a test that starts an open and
     * reads the device without this sees no camera even though the open is
     * under way.
     */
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

    /** A screen with the given permissions allowed and a camera to open. */
    private fun screen(vararg granted: String): TeleprompterActivity {
        shadowOf(app()).grantPermissions(*granted)
        registerCamera()
        val activity = Robolectric.buildActivity(TeleprompterActivity::class.java).setup().get()
        setField(activity, "previewView", PreviewSurfaceView(activity, Surface(SurfaceTexture(0))))
        return activity
    }

    private fun open(activity: TeleprompterActivity) {
        val m = TeleprompterActivity::class.java.getDeclaredMethod("openCamera")
        m.isAccessible = true
        m.invoke(activity)
        idle(activity)
    }

    private fun call(activity: TeleprompterActivity, name: String) {
        val m = TeleprompterActivity::class.java.getDeclaredMethod(name)
        m.isAccessible = true
        m.invoke(activity)
    }

    private fun startRecording(activity: TeleprompterActivity) {
        val m = TeleprompterActivity::class.java.getDeclaredMethod("startRecording")
        m.isAccessible = true
        m.invoke(activity)
        idle(activity)
    }

    private fun stopRecording(activity: TeleprompterActivity) {
        val m = TeleprompterActivity::class.java.getDeclaredMethod("stopRecording")
        m.isAccessible = true
        m.invoke(activity)
    }

    @Test
    fun anAllowedCameraPermissionOpensTheCamera() {
        val activity = screen(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)

        activity.onCameraPermissionAnswer(cameraAllowed = true)
        // The camera opens on its own thread: the answer starts the open, and
        // the device arrives after the camera thread has run.
        idle(activity)

        assertNotNull(
            "the allowed camera was not opened; status=${status(activity)} " +
                "thread=${field<Any?>(activity, "cameraThread")}",
            field<Any?>(activity, "camera")
        )
    }

    @Test
    fun aRefusedCameraPermissionSaysWhatIsMissing() {
        val activity = screen()

        activity.onCameraPermissionAnswer(cameraAllowed = false)

        assertNull(field<Any?>(activity, "camera"))
        assertEquals("bidik needs the camera to record this clip", status(activity))
    }

    /**
     * A refused answer for a permission that is in fact allowed changes
     * nothing: the screen reads the system, not the answer, so the sound line
     * is refreshed and no warning appears.
     */
    @Test
    fun aRefusedAnswerForAnAllowedCameraOnlyRefreshesTheSoundLine() {
        val activity = screen(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)

        activity.onCameraPermissionAnswer(cameraAllowed = false)

        assertTrue(
            "the screen warned about a camera it has: ${status(activity)}",
            !status(activity).contains("needs the camera")
        )
        assertTrue(
            "the sound line was not refreshed: ${status(activity)}",
            status(activity).contains("ready")
        )
    }

    @Test
    fun theSetButtonTakesTheTypedLengthAndIgnoresWhatIsNotANumber() {
        val activity = screen(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)
        activity.showClipLengthDialog()

        activity.applyTypedClipLength("90")
        assertEquals("the typed length was not taken", 90_000L, field<Long>(activity, "clipMs"))

        activity.applyTypedClipLength("nonsense")
        assertEquals("a field with no number changed the length",
            90_000L, field<Long>(activity, "clipMs"))
    }

    /** A touch the screen gives no meaning to is not consumed. */
    @Test
    fun aTouchTheScreenDoesNotUnderstandIsNotConsumed() {
        val activity = screen(Manifest.permission.CAMERA)
        val preview = field<View>(activity, "previewView")
        val listener = field<View.OnTouchListener?>(activity, "dragOverlay")
        assertNotNull("the script block takes no touches at all", listener)
        requireNotNull(listener)

        val hover = MotionEvent.obtain(0L, 0L, MotionEvent.ACTION_HOVER_MOVE, 10f, 10f, 0)

        assertFalse(
            "a touch action the screen has no arm for was consumed",
            listener.onTouch(preview, hover)
        )
    }

    /** A surface the camera cannot draw on yet: no session is asked for. */
    @Test
    fun aPreviewWithNoUsableSurfaceStartsNoSession() {
        val activity = screen(Manifest.permission.CAMERA)
        // A surface that has been released is the state the holder reports
        // before the window is laid out: nothing can be drawn on it.
        val dead = Surface(SurfaceTexture(0)).also { it.release() }
        setField(activity, "previewView", PreviewSurfaceView(activity, dead))

        open(activity)

        assertNotNull("the camera was not opened at all", field<Any?>(activity, "camera"))
        assertNull("a session was configured over a surface with no buffer",
            field<Any?>(activity, "session"))
    }

    /** The camera that is there but will not feed the preview says so. */
    @Test
    fun aPreviewThatWillNotConfigureSaysTheCameraWouldNotStart() {
        val activity = screen(Manifest.permission.CAMERA)

        activity.onPreviewConfigureFailed()
        idle(activity)

        assertEquals("the camera would not start", status(activity))
    }

    @Test
    fun aClipCannotCountDownWhileTheMicrophoneTestRuns() {
        val activity = screen(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)
        val running = Thread { Thread.sleep(5_000) }.also { it.start() }
        try {
            setField(activity, "micTestThread", running)

            call(activity, "beginCountdown")

            assertEquals("wait for the microphone test to finish", status(activity))
            assertFalse("the screen counted down during the microphone test",
                activity.countingNow())
        } finally {
            running.interrupt()
        }
    }

    /**
     * The countdown's own log line: when the numeral is not placed by a frame
     * layout, the screen logs -1 rather than guessing a position.
     */
    @Test
    fun theCountdownRunsWhenItsNumeralIsPlacedByAnotherLayout() {
        val activity = screen(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)
        val numeral = field<TextView>(activity, "countdownText")
        numeral.layoutParams = LinearLayout.LayoutParams(-2, -2)

        call(activity, "beginCountdown")

        assertTrue("the countdown did not start counting", activity.countingNow())
        assertEquals(View.VISIBLE, numeral.visibility)
        assertEquals("3", numeral.text.toString())
    }

    /** With the microphone refused the clip records video only. */
    @Test
    fun aClipWithoutTheMicrophoneRecordsVideoOnly() {
        val activity = screen(Manifest.permission.CAMERA)
        open(activity)

        startRecording(activity)

        assertTrue("the clip did not start", field<Boolean>(activity, "recording"))
        assertFalse("the screen thinks it has the microphone", activity.micGrantedNow())
    }

    /**
     * A clip that ends with frames on disk is kept and named. A JVM's shadowed
     * encoder writes no frames, so the bytes the encoder would have written are
     * put there by the test; the screen's own decision about them is what this
     * pins.
     */
    @Test
    fun aStoppedClipWithFramesIsSaved() {
        val activity = screen(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)
        open(activity)
        startRecording(activity)
        val file = field<File?>(activity, "output")
        assertNotNull("no file was chosen for the clip", file)
        file!!.writeBytes(ByteArray(2048))
        setField(activity, "recorder", null)

        stopRecording(activity)

        assertTrue("the saved clip was removed: $file", file.exists())
        assertTrue(
            "the screen did not say the clip was saved: ${status(activity)}",
            status(activity).contains("saved")
        )
        assertEquals(View.GONE, field<View>(activity, "recBadge").visibility)
    }
}
