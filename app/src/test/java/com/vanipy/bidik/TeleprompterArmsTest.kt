package com.vanipy.bidik

import android.Manifest
import android.app.Application
import android.content.Context
import android.graphics.Canvas
import android.graphics.Rect
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.MediaRecorder
import android.os.HandlerThread
import android.os.Looper
import android.view.MotionEvent
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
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
 * The arms left on the camera screen that a JVM can reach: the touch handler's
 * drag and cancel, the two ways a clip can be asked for with no camera to
 * record it, and the microphone test reporting what it hears.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TeleprompterArmsTest {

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

    private fun idle(activity: TeleprompterActivity) {
        shadowOf(Looper.getMainLooper()).idle()
        field<HandlerThread?>(activity, "cameraThread")?.let { shadowOf(it.looper).idle() }
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun screen(vararg granted: String): TeleprompterActivity {
        shadowOf(app()).grantPermissions(*granted)
        val manager = app().getSystemService(Context.CAMERA_SERVICE) as CameraManager
        val chars = ShadowCameraCharacteristics.newCameraCharacteristics()
        val shadowChars = Shadow.extract<ShadowCameraCharacteristics>(chars)
        shadowChars.set(CameraCharacteristics.SENSOR_ORIENTATION, 90)
        shadowChars.set(CameraCharacteristics.LENS_FACING, CameraCharacteristics.LENS_FACING_FRONT)
        shadowOf(manager).addCamera("0", chars)
        val activity = Robolectric.buildActivity(TeleprompterActivity::class.java).setup().get()
        setField(activity, "previewView", PreviewSurfaceView(activity, Surface(SurfaceTexture(0))))
        return activity
    }

    private fun call(activity: TeleprompterActivity, name: String) {
        val m = TeleprompterActivity::class.java.getDeclaredMethod(name)
        m.isAccessible = true
        m.invoke(activity)
    }

    private fun touch(activity: TeleprompterActivity, action: Int, x: Float, y: Float): Boolean {
        val listener = field<View.OnTouchListener?>(activity, "dragOverlay")!!
        val event = MotionEvent.obtain(0L, 0L, action, x, y, 0)
        return listener.onTouch(field<View>(activity, "promptScroll"), event)
    }

    @Test
    fun aDragMovesTheBlockAndKeepsWhereItWasPut() {
        val activity = screen(Manifest.permission.CAMERA)
        // A fresh install has no script, so the screen opens in editing mode
        // and the block takes no touches until that is done.
        activity.setEditing(false)

        touch(activity, MotionEvent.ACTION_DOWN, 10f, 10f)
        touch(activity, MotionEvent.ACTION_MOVE, 260f, 200f)
        touch(activity, MotionEvent.ACTION_UP, 260f, 200f)

        assertNotEquals(
            "the drag did not move the block",
            0,
            field<Int>(activity, "overlayOffsetX")
        )
        assertEquals(
            "the dragged position was not kept",
            field<Int>(activity, "overlayOffsetX"),
            TeleprompterScript.offsetX(activity)
        )
    }

    @Test
    fun aCancelledTouchLeavesNoDragBehind() {
        val activity = screen(Manifest.permission.CAMERA)
        activity.setEditing(false)
        touch(activity, MotionEvent.ACTION_DOWN, 10f, 10f)
        touch(activity, MotionEvent.ACTION_MOVE, 260f, 200f)

        touch(activity, MotionEvent.ACTION_CANCEL, 260f, 200f)

        assertFalse("a cancelled touch stayed a drag", field<Boolean>(activity, "dragged"))
    }

    @Test
    fun whileTheScriptIsEditedTheBlockTakesNoTouches() {
        val activity = screen(Manifest.permission.CAMERA)
        activity.setEditing(true)

        assertFalse(
            "the script block took a touch while it was being edited",
            touch(activity, MotionEvent.ACTION_DOWN, 10f, 10f)
        )
    }

    @Test
    fun aCountdownWithoutTheCameraSaysWhatIsMissing() {
        val activity = screen()

        call(activity, "beginCountdown")

        assertEquals("bidik needs the camera to record this clip", status(activity))
        assertFalse("the screen counted down with no camera", activity.countingNow())
    }

    @Test
    fun aClipWithNoCameraOpenSaysTheCameraIsNotReady() {
        val activity = screen(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)
        setField(activity, "counting", true)

        call(activity, "startRecording")

        assertEquals("the camera is not ready yet", status(activity))
        assertFalse("the screen says it is counting down with nothing to record",
            activity.countingNow())
        assertEquals(View.VISIBLE, field<View>(activity, "startBtn").visibility)
    }

    /** The microphone test ends with a plain verdict, whatever it heard. */
    @Test
    fun theMicrophoneTestEndsWithAVerdict() {
        val activity = screen(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)

        activity.startMicTest()
        val thread = field<Thread?>(activity, "micTestThread")
        thread?.join(5_000)
        idle(activity)

        assertTrue(
            "the microphone test said nothing: ${status(activity)}",
            status(activity).contains("microphone:")
        )
        assertTrue(
            "the test button was left disabled",
            field<View>(activity, "micTestBtn").isEnabled
        )
        assertEquals(View.GONE, field<View>(activity, "micMeter").visibility)
    }

    /**
     * The louder of the two sources is the one the next take prefers. Both
     * sources are listened to every time, and the reading he spoke into is
     * remembered with the source that heard it.
     */
    @Test
    fun theMicrophoneTestPrefersTheLouderSource() {
        val activity = screen(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)
        activity.streamMic = { source, _, _, onLevel ->
            if (source == MediaRecorder.AudioSource.CAMCORDER) {
                onLevel(900)
                900
            } else {
                onLevel(100)
                100
            }
        }

        activity.startMicTest()
        field<Thread?>(activity, "micTestThread")?.join(5_000)
        idle(activity)

        assertEquals(
            "the next take would record from the source that heard less",
            MediaRecorder.AudioSource.CAMCORDER,
            TeleprompterScript.spokenSource(activity)
        )
        assertEquals(900, TeleprompterScript.spokenPeak(activity))
        assertTrue(
            "the verdict did not say it was hearing him: ${status(activity)}",
            status(activity).contains("microphone:") &&
                !status(activity).contains("check the phone's mic")
        )
    }

    @Test
    fun aMicrophoneTestWithNoMicrophoneAsksForItAndStartsNothing() {
        val activity = screen(Manifest.permission.CAMERA)

        activity.startMicTest()

        assertFalse("a test ran without a microphone", activity.isMeterRunningForTest)
        assertEquals(View.GONE, field<View>(activity, "micMeter").visibility)
    }
}
