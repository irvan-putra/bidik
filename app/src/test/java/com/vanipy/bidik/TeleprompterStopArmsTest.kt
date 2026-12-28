package com.vanipy.bidik

import android.app.Application
import android.media.MediaRecorder
import android.os.Looper
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File

/**
 * The stop arms a person reaches but no test did: a second stop arriving while the
 * first is still unwinding, and a stop with no camera open.
 *
 * The first is the timer and the Stop button both firing, or the button and the
 * screen going away. The screen guards it with `stopping`, and the only way to be
 * inside that guard is to be re-entered from the stop itself - so the recorder here
 * calls stop again from inside its own stop, which is the same moment in the same
 * thread as the race, without racing two threads to get there.
 *
 * The second is a recording that ends with no camera ever opened: nothing to close,
 * nothing to restart the preview on, and the clip still saved.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TeleprompterStopArmsTest {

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

    private fun call(activity: TeleprompterActivity, name: String) {
        val m = TeleprompterActivity::class.java.getDeclaredMethod(name)
        m.isAccessible = true
        m.invoke(activity)
    }

    private fun status(activity: TeleprompterActivity): String =
        field<TextView>(activity, "statusLine").text.toString()

    private fun idle(activity: TeleprompterActivity) {
        shadowOf(Looper.getMainLooper()).idle()
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun screen(): TeleprompterActivity =
        Robolectric.buildActivity(TeleprompterActivity::class.java).setup().get()

    /** A recorder that never got a frame: stop() throws, as the encoder's does. */
    private inner class RefusingRecorder : MediaRecorder() {
        override fun stop() {
            throw IllegalStateException("no frame reached the encoder")
        }
    }

    /**
     * The stop the encoder refuses, with no output file left to remove: the
     * take is lost and the screen says so rather than leaving the last message
     * on the line.
     */
    /**
     * The same refused stop with a file on disk: the take is unplayable, so the
     * file is removed rather than left in the list.
     */
    @Test
    fun aStopTheEncoderRefusesRemovesTheUnplayableFile() {
        val activity = screen()
        val file = File(app().cacheDir, "half-written.mp4").apply { writeBytes(ByteArray(8)) }
        setField(activity, "recorder", RefusingRecorder())
        setField(activity, "output", file)
        setField(activity, "recording", true)

        call(activity, "stopRecording")
        idle(activity)

        assertTrue("a take the encoder refused was left on disk", !file.exists())
        assertEquals("nothing was saved", status(activity))
    }

    @Test
    fun aStopTheEncoderRefusesWithNoFileSaysNothingWasSaved() {
        val activity = screen()
        setField(activity, "recorder", RefusingRecorder())
        setField(activity, "output", null)
        setField(activity, "recording", true)

        call(activity, "stopRecording")
        idle(activity)

        assertEquals("nothing was saved", status(activity))
    }

    /** A recorder whose stop re-enters the screen's stop, the way a second tap would. */
    private inner class ReentrantRecorder(
        private val activity: TeleprompterActivity
    ) : MediaRecorder() {
        var sawStopping = false
        var reentered = false

        override fun stop() {
            reentered = true
            sawStopping = field(activity, "stopping")
            call(activity, "stopRecording")
        }
    }

    @Test
    fun aSecondStopWhileTheFirstIsUnwindingReturnsAtTheGuard() {
        val activity = screen()
        val file = File(app().cacheDir, "double-stop.mp4").apply { writeBytes(ByteArray(64)) }
        val recorder = ReentrantRecorder(activity)
        setField(activity, "recorder", recorder)
        setField(activity, "output", file)
        setField(activity, "recording", true)
        setField(activity, "startedAt", System.currentTimeMillis() - 2_000)

        call(activity, "stopRecording")
        idle(activity)

        assertTrue("the recorder never re-entered the stop", recorder.reentered)
        assertTrue("the second stop ran past the guard", recorder.sawStopping)
        assertTrue("the first stop did not finish", !field<Boolean>(activity, "stopping"))
        assertTrue("the clip the first stop saved was lost", file.exists())
        assertTrue("the screen did not say it saved: '${status(activity)}'",
            status(activity).startsWith("saved "))
    }

    @Test
    fun aStopWithNoCameraOpenStillSavesAndClosesNothing() {
        val activity = screen()
        val file = File(app().cacheDir, "no-camera.mp4").apply { writeBytes(ByteArray(64)) }
        setField(activity, "recorder", MediaRecorder())
        setField(activity, "output", file)
        setField(activity, "recording", true)
        setField(activity, "startedAt", System.currentTimeMillis() - 2_000)
        setField(activity, "camera", null)

        call(activity, "stopRecording")
        idle(activity)

        assertTrue("the clip was not saved with no camera open", file.exists())
        assertEquals("nothing was saved", "saved ${file.name} - it is in the list on the main screen",
            status(activity))
        assertFalse("the screen still says it is recording", field<Boolean>(activity, "recording"))
    }

    @Test
    fun resumingBeforeThePreviewSurfaceExistsOpensNoCamera() {
        val controller = Robolectric.buildActivity(TeleprompterActivity::class.java).setup()
        val activity = controller.get()

        controller.pause()
        controller.resume()
        idle(activity)

        assertTrue("a camera was opened with no preview surface",
            field<Any?>(activity, "camera") == null)
    }
}
