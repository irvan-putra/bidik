package com.vanipy.bidik

import android.media.MediaRecorder
import android.os.Looper
import android.view.View
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito.mock
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.time.Duration

/**
 * Arms of the screen that a person reaches but no test had: typing while the
 * clip records, a stop that arrives while a stop is unwinding, a take that
 * wrote nothing, and the saved word staying while the next take records.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TeleprompterBranchArmsTest {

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

    private fun call(activity: TeleprompterActivity, name: String, vararg args: Any?) {
        val types = args.map { it!!::class.java }.toTypedArray()
        val m = TeleprompterActivity::class.java.getDeclaredMethod(name, *types)
        m.isAccessible = true
        m.invoke(activity, *args)
    }

    private fun status(activity: TeleprompterActivity): String =
        field<TextView>(activity, "statusLine").text.toString()

    private fun screen(): TeleprompterActivity =
        Robolectric.buildActivity(TeleprompterActivity::class.java).setup().get()

    /** A recorder whose stop is quiet, so the stop path runs to the end. */
    private inner class QuietRecorder : MediaRecorder() {
        override fun stop() {}
    }

    @Test
    fun aTakeWithNoSizeSaysTheCameraIsNotReady() {
        val activity = screen()
        setField(activity, "camera", mock(android.hardware.camera2.CameraDevice::class.java))
        setField(activity, "chosen", null)

        call(activity, "startRecording")

        assertEquals("the camera is not ready yet", status(activity))
    }

    @Test
    fun aStopWhileAStopIsUnwindingDoesNothing() {
        val activity = screen()
        setField(activity, "recording", true)
        setField(activity, "stopping", true)

        call(activity, "stopRecording")

        assertTrue("a second stop cleared the flag the first one owns",
            field<Boolean>(activity, "stopping"))
    }

    @Test
    fun aTakeThatWroteNothingSaysNothingWasSaved() {
        val activity = screen()
        val empty = File(ApplicationProvider.getApplicationContext<android.app.Application>().cacheDir,
            "empty-take.mp4").apply { writeBytes(ByteArray(0)) }
        setField(activity, "recorder", QuietRecorder())
        setField(activity, "output", empty)
        setField(activity, "recording", true)

        call(activity, "stopRecording")

        assertEquals("nothing was saved", status(activity))
    }

    @Test
    fun theSavedWordStaysWhileRecording() {
        val activity = screen()
        setField(activity, "recording", true)
        val countdown = field<TextView>(activity, "countdownText")
        countdown.visibility = View.VISIBLE

        call(activity, "flash", "saved")
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(2_000))

        assertFalse("the saved word was taken away while the next take records",
            countdown.visibility == View.GONE)
    }

    @Test
    fun aStopWithNoFileToCheckSaysNothingWasSaved() {
        val activity = screen()
        setField(activity, "recorder", QuietRecorder())
        setField(activity, "output", null)
        setField(activity, "recording", true)

        call(activity, "stopRecording")

        assertEquals("nothing was saved", status(activity))
    }

    @Test
    fun aStopWithNothingToStopStillRunsTheRest() {
        val activity = screen()
        setField(activity, "recorder", null)
        setField(activity, "output", null)
        setField(activity, "recording", true)
        setField(activity, "stopping", false)

        call(activity, "stopRecording")

        assertEquals("nothing was saved", status(activity))
        assertFalse("the stop left the screen unwinding", field<Boolean>(activity, "stopping"))
    }

    @Test
    fun aTakeWithNoCameraSaysTheCameraIsNotReady() {
        val activity = screen()
        setField(activity, "camera", null)
        setField(activity, "chosen", CameraSizes.Size(720, 1280))

        call(activity, "startRecording")

        assertEquals("the camera is not ready yet", status(activity))
    }

    @Test
    fun theSavedWordGoesWhenNoTakeIsRecording() {
        val activity = screen()
        setField(activity, "recording", false)
        val countdown = field<TextView>(activity, "countdownText")
        countdown.visibility = View.VISIBLE

        call(activity, "flash", "saved")
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(2_000))

        assertTrue("the saved word stayed on screen after a take",
            countdown.visibility == View.GONE)
    }
}
