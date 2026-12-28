package com.vanipy.bidik

import android.Manifest
import android.app.Application
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.os.HandlerThread
import android.os.Looper
import android.view.Surface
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
import org.robolectric.shadows.ShadowCameraCharacteristics

/**
 * The capture session's two arms, run without a camera.
 *
 * The session is the boundary the screen cannot make in a JVM: what it does when
 * the camera says the session is ready, and what it does when the camera refuses
 * it. Both are the screen's own work, so both are fired here through the seam the
 * screen already had for asking for a session.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TeleprompterSessionSeamTest {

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

    private fun call(activity: TeleprompterActivity, name: String) {
        val m = TeleprompterActivity::class.java.getDeclaredMethod(name)
        m.isAccessible = true
        m.invoke(activity)
    }

    /** A camera that exists and faces the user, which is what the screen needs. */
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

    /** What the screen asked the session for, and what it closed. */
    private class FakeHandle : TeleprompterActivity.SessionHandle {
        val requests = mutableListOf<Pair<Int, List<Surface>>>()
        var closed = false
        var onRequest: (() -> Unit)? = null

        override fun repeatingRequest(template: Int, targets: List<Surface>) {
            requests += template to targets
            onRequest?.invoke()
        }

        override fun close() {
            closed = true
        }
    }

    private fun screen(): TeleprompterActivity {
        shadowOf(app()).grantPermissions(
            Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO
        )
        return Robolectric.buildActivity(TeleprompterActivity::class.java).setup().get()
    }

    @Test
    fun aPreviewSessionThatIsReadySaysTheClipStopsItself() {
        addCamera()
        val activity = screen()
        val handle = FakeHandle()

        activity.previewSessionEvents(android.view.Surface(android.graphics.SurfaceTexture(0)))
            .onReady(handle)
        idle(activity)

        assertEquals(listOf(CameraDevice.TEMPLATE_PREVIEW to 1),
            handle.requests.map { it.first to it.second.size })
        assertTrue(
            "the screen did not say it was ready: ${status(activity)}",
            status(activity).startsWith("ready - the clip stops itself at ")
        )
    }

    /**
     * The camera takes the session and then refuses the request on it: a real
     * state on a phone whose camera service is busy, and the arm that only the
     * camera can produce. The screen logs it and leaves the line alone, because
     * the refusal says nothing the person can act on.
     */
    @Test
    fun aPreviewSessionThatRefusesItsRequestIsLoggedNotCrashing() {
        addCamera()
        val activity = screen()
        val handle = FakeHandle()
        handle.onRequest = { throw IllegalStateException("the session refused the request") }
        val before = status(activity)

        activity.previewSessionEvents(android.view.Surface(android.graphics.SurfaceTexture(0)))
            .onReady(handle)
        idle(activity)

        assertEquals("a refused request changed the status line", before, status(activity))
    }

    /**
     * A preview that reports ready while a take is recording: the line belongs
     * to the take, and the preview must not write over it.
     */
    @Test
    fun aPreviewThatReportsReadyDuringATakeLeavesTheLineAlone() {
        addCamera()
        val activity = screen()
        setField(activity, "recording", true)
        val before = status(activity)

        activity.previewSessionEvents(android.view.Surface(android.graphics.SurfaceTexture(0)))
            .onReady(FakeHandle())
        idle(activity)

        assertEquals("a preview reported ready over a recording", before, status(activity))
    }

    @Test
    fun aPreviewSessionThatFailsSaysTheCameraWouldNotStart() {
        addCamera()
        val activity = screen()
        activity.previewSessionEvents(android.view.Surface(android.graphics.SurfaceTexture(0)))
            .onFailed()
        idle(activity)

        assertEquals("the camera would not start", status(activity))
    }

    @Test
    fun aRecordingSessionThatIsReadyStartsTheRecorderAndSwapsTheButtons() {
        addCamera()
        val activity = screen()
        val sessions = mutableListOf<TeleprompterActivity.SessionEvents>()
        activity.openSession = { _, _, e, _ -> sessions += e }
        call(activity, "openCamera")
        idle(activity)
        call(activity, "startRecording")
        idle(activity)
        // The preview asked first, the recording session second.
        val events = sessions.last()
        val handle = FakeHandle()

        events.onReady(handle)
        idle(activity)

        assertEquals(listOf(CameraDevice.TEMPLATE_RECORD to 2),
            handle.requests.map { it.first to it.second.size })
        assertTrue("the screen does not think it is recording",
            field<Boolean>(activity, "recording"))
        assertEquals("the Start button stayed on screen", View.GONE,
            field<View>(activity, "startBtn").visibility)
        assertEquals("the Stop button did not appear", View.VISIBLE,
            field<View>(activity, "stopBtn").visibility)
        assertFalse("the screen said the recorder would not start",
            status(activity) == "the recorder would not start")
    }

    /**
     * The session arrives after the take's output file has gone - the recorder
     * is still there, the file it was writing to is not. Nothing is marked
     * active because there is nothing to mark, and the take still starts.
     */
    @Test
    fun aRecordingThatStartsWithNoOutputFileStillStarts() {
        addCamera()
        val activity = screen()
        val sessions = mutableListOf<TeleprompterActivity.SessionEvents>()
        activity.openSession = { _, _, e, _ -> sessions += e }
        call(activity, "openCamera")
        idle(activity)
        call(activity, "startRecording")
        idle(activity)
        val events = sessions.last()
        setField(activity, "output", null)

        events.onReady(FakeHandle())
        idle(activity)

        assertTrue(
            "a take with no output file did not start",
            field<Boolean>(activity, "recording")
        )
    }

    @Test
    fun aRecordingSessionThatFailsSaysTheCameraWouldNotStartRecording() {
        addCamera()
        val activity = screen()
        val sessions = mutableListOf<TeleprompterActivity.SessionEvents>()
        activity.openSession = { _, _, e, _ -> sessions += e }
        call(activity, "openCamera")
        idle(activity)
        call(activity, "startRecording")
        idle(activity)

        sessions.last().onFailed()
        idle(activity)

        assertEquals("the camera would not start recording", status(activity))
        assertFalse("the screen says it is recording with no session",
            field<Boolean>(activity, "recording"))
        assertTrue("the Start button was not given back",
            field<View>(activity, "startBtn").isEnabled)
    }

    /**
     * The session arrives after the recorder has gone. Nothing is writing the
     * clip, so the screen must not say it is recording one.
     */
    @Test
    fun aRecordingSessionThatArrivesWithNoRecorderSaysSo() {
        addCamera()
        val activity = screen()
        val sessions = mutableListOf<TeleprompterActivity.SessionEvents>()
        activity.openSession = { _, _, e, _ -> sessions += e }
        call(activity, "openCamera")
        idle(activity)
        call(activity, "startRecording")
        idle(activity)
        setField(activity, "recorder", null)

        sessions.last().onReady(FakeHandle())
        idle(activity)

        assertEquals("the recorder would not start", status(activity))
        assertFalse("the screen says it is recording with no recorder",
            field<Boolean>(activity, "recording"))
    }

    /**
     * The session arrives before a stream size was ever chosen, which is a log
     * line with no size to report - the take still starts.
     */
    @Test
    fun aRecordingThatStartsWithNoSizeChosenStillStarts() {
        addCamera()
        val activity = screen()
        val sessions = mutableListOf<TeleprompterActivity.SessionEvents>()
        activity.openSession = { _, _, e, _ -> sessions += e }
        call(activity, "openCamera")
        idle(activity)
        call(activity, "startRecording")
        idle(activity)
        setField(activity, "chosen", null)

        sessions.last().onReady(FakeHandle())
        idle(activity)

        assertTrue("a take with no size chosen did not start",
            field<Boolean>(activity, "recording"))
    }

    /**
     * The stop of a take that did open a session closes it and lets the screen
     * forget it, so the next take starts on a fresh one.
     */
    @Test
    fun aStopClosesTheSessionTheTakeOpened() {
        addCamera()
        val activity = screen()
        val sessions = mutableListOf<TeleprompterActivity.SessionEvents>()
        activity.openSession = { _, _, e, _ -> sessions += e }
        call(activity, "openCamera")
        idle(activity)
        call(activity, "startRecording")
        idle(activity)
        val handle = FakeHandle()
        sessions.last().onReady(handle)
        idle(activity)

        call(activity, "stopRecording")
        idle(activity)

        assertTrue("the session the take opened was not closed", handle.closed)
        assertNull("the screen kept a session it had closed",
            field<Any?>(activity, "session"))
    }

    /**
     * A stop while the camera is open but the session never arrived: there is
     * nothing to close, and the preview still comes back.
     */
    @Test
    fun aStopWithNoSessionStillKeepsTheCamera() {
        addCamera()
        val activity = screen()
        activity.openSession = { _, _, _, _ -> }
        call(activity, "openCamera")
        idle(activity)
        call(activity, "startRecording")
        idle(activity)
        // The session never arrived, but the take is running.
        setField(activity, "recording", true)

        call(activity, "stopRecording")
        idle(activity)

        assertNotNull("the camera was let go by a stop with no session",
            field<CameraDevice?>(activity, "camera"))
    }

    @Test
    fun aRecorderThatWillNotStartSaysSoAndGivesTheButtonsBack() {
        addCamera()
        val activity = screen()
        val sessions = mutableListOf<TeleprompterActivity.SessionEvents>()
        activity.openSession = { _, _, e, _ -> sessions += e }
        call(activity, "openCamera")
        idle(activity)
        call(activity, "startRecording")
        idle(activity)
        val handle = FakeHandle()
        handle.onRequest = { throw IllegalStateException("the encoder refused") }

        sessions.last().onReady(handle)
        idle(activity)

        assertEquals("the recorder would not start", status(activity))
        assertFalse("the screen says it is recording after the recorder refused",
            field<Boolean>(activity, "recording"))
        assertTrue("the Start button was not given back",
            field<View>(activity, "startBtn").isEnabled)
    }
}
