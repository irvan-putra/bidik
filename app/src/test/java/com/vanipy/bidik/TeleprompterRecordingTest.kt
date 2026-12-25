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
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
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
 * A whole clip: the screen's own startRecording and stopRecording, with the
 * camera and the recorder both driven by Robolectric.
 *
 * The probe that came before this file asked whether the recorder's surface is
 * something a test can have. It is: the shadowed MediaRecorder hands one over,
 * the second capture session configures over the preview surface plus it, and
 * the screen sets `recording` the way it does on a phone. So there is nothing
 * to change in the screen and nothing to fake beyond the preview surface, which
 * a SurfaceView cannot supply here - see [PreviewSurfaceView].
 *
 * What a JVM cannot supply is a real MP4: the shadowed encoder writes no frames,
 * so a stopped clip has no bytes and the screen takes its "nothing was saved"
 * path. That is the honest limit of these tests, and they assert the screen's
 * behaviour on both sides of it rather than pretending the file has content.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TeleprompterRecordingTest {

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
     * Lets the camera thread work, then the main thread the work it posted back.
     * The order matters: the recording session is configured on the camera
     * thread, and the screen only switches its buttons in a `main.post` from
     * that callback, so a single main idle would miss it.
     */
    private fun idle(activity: TeleprompterActivity) {
        shadowOf(Looper.getMainLooper()).idle()
        field<HandlerThread?>(activity, "cameraThread")?.let { shadowOf(it.looper).idle() }
        shadowOf(Looper.getMainLooper()).idle()
    }

    /** A screen with the permission, a camera registered and the preview surface in place. */
    private fun screenWithACamera(): TeleprompterActivity {
        shadowOf(app()).grantPermissions(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)
        val manager = app().getSystemService(Context.CAMERA_SERVICE) as CameraManager
        val chars = ShadowCameraCharacteristics.newCameraCharacteristics()
        val shadowChars = Shadow.extract<ShadowCameraCharacteristics>(chars)
        shadowChars.set(CameraCharacteristics.SENSOR_ORIENTATION, 90)
        shadowChars.set(CameraCharacteristics.LENS_FACING, CameraCharacteristics.LENS_FACING_FRONT)
        shadowOf(manager).addCamera("0", chars)

        val activity = Robolectric.buildActivity(TeleprompterActivity::class.java).setup().get()
        setField(activity, "previewView", PreviewSurfaceView(activity, Surface(SurfaceTexture(0))))
        val open = TeleprompterActivity::class.java.getDeclaredMethod("openCamera")
        open.isAccessible = true
        open.invoke(activity)
        idle(activity)
        return activity
    }

    private fun startRecording(activity: TeleprompterActivity) {
        val m = TeleprompterActivity::class.java.getDeclaredMethod("startRecording")
        m.isAccessible = true
        m.invoke(activity)
        idle(activity)
    }

    /**
     * Stops the clip and does not idle afterwards on purpose: the screen's own
     * idle tick keeps rewriting the status line every 100 ms, so the line the
     * stop just set is read before the ticker can overwrite it.
     */
    private fun stopRecording(activity: TeleprompterActivity) {
        val m = TeleprompterActivity::class.java.getDeclaredMethod("stopRecording")
        m.isAccessible = true
        m.invoke(activity)
    }

    @Test
    fun aClipStartsAndTheScreenSwitchesToStop() {
        val activity = screenWithACamera()
        assertNotNull("the camera did not open, so nothing below means anything", field<Any?>(activity, "session"))

        startRecording(activity)

        assertTrue("the screen did not record", field<Boolean>(activity, "recording"))
        assertNotNull("no recorder was kept", field<Any?>(activity, "recorder"))
        val output = field<File?>(activity, "output")
        assertNotNull("no file was chosen for the clip", output)
        assertTrue("the clip is not an mp4: $output", output!!.name.endsWith(".mp4"))
        assertNotNull("the recording session was not configured", field<Any?>(activity, "session"))
        assertEquals(View.GONE, field<View>(activity, "startBtn").visibility)
        assertEquals(View.VISIBLE, field<View>(activity, "stopBtn").visibility)
    }

    @Test
    fun aStoppedClipWithNoFramesSaysNothingWasSaved() {
        val activity = screenWithACamera()
        startRecording(activity)
        assertTrue(field<Boolean>(activity, "recording"))
        val file = field<File?>(activity, "output")
        assertNotNull(file)

        stopRecording(activity)

        assertFalse("the screen is still recording", field<Boolean>(activity, "recording"))
        assertNull("the recorder outlived the clip", field<Any?>(activity, "recorder"))
        assertNull("the file outlived the clip", field<Any?>(activity, "output"))
        // The shadowed encoder writes no frames, so there is nothing to keep
        // and the screen says so rather than listing an empty file.
        assertEquals("nothing was saved", status(activity))
        // The shadowed encoder wrote no frames, so the unplayable file is
        // removed rather than listed: that is the durable evidence, where the
        // status line is rewritten by the idle ticker a moment later.
        assertFalse("an empty clip was left behind: $file", file!!.exists())
        assertEquals(View.VISIBLE, field<View>(activity, "startBtn").visibility)
        assertEquals(View.GONE, field<View>(activity, "stopBtn").visibility)
    }

    @Test
    fun stoppingTwiceIsSafe() {
        val activity = screenWithACamera()
        startRecording(activity)

        stopRecording(activity)
        stopRecording(activity)

        assertFalse(field<Boolean>(activity, "recording"))
        assertEquals("the second stop changed the status line", "nothing was saved", status(activity))
    }

    @Test
    fun theTapeStopsTheClipWhenItsTimeIsUp() {
        val activity = screenWithACamera()
        startRecording(activity)
        // The clip's own clock, moved back by its whole length: the next tick
        // is past the end, which is the arm the timer takes on a phone.
        setField(activity, "startedAt", System.currentTimeMillis() - TeleprompterScript.CLIP_MS - 1L)

        val tick = TeleprompterActivity::class.java.getDeclaredMethod("tickTape")
        tick.isAccessible = true
        tick.invoke(activity)

        assertFalse("the tape ran past the clip's length", field<Boolean>(activity, "recording"))
        assertEquals("nothing was saved", status(activity))
    }

    @Test
    fun aTickWithNoRecordingDoesNothing() {
        val activity = screenWithACamera()
        val before = status(activity)

        val tick = TeleprompterActivity::class.java.getDeclaredMethod("tickTape")
        tick.isAccessible = true
        tick.invoke(activity)

        assertFalse(field<Boolean>(activity, "recording"))
        assertEquals("a tick with nothing recording changed the screen", before, status(activity))
    }
}
