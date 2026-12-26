package com.vanipy.bidik

import android.app.Application
import android.media.MediaRecorder
import android.os.HandlerThread
import android.os.Looper
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * The stop that fails: the recorder refuses when the clip ends.
 *
 * A recorder is a thing that can fail at every step, and this is the step a JVM
 * can drive by handing the screen a recorder that throws. What matters to a
 * person is what the screen says and whether a half-written file is left in the
 * list, so those are what this asserts.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TeleprompterStopFailureTest {

    /** A recorder that will not stop, and will not release either. */
    private class StuckStopRecorder : MediaRecorder() {
        override fun stop() {
            throw IllegalStateException("the encoder stopped without a track")
        }

        override fun reset() {
            throw IllegalStateException("the recorder cannot be reset")
        }

        override fun release() {
            throw IllegalStateException("the recorder is already gone")
        }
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

    private fun call(activity: TeleprompterActivity, name: String) {
        val m = TeleprompterActivity::class.java.getDeclaredMethod(name)
        m.isAccessible = true
        m.invoke(activity)
    }

    private fun screen(): TeleprompterActivity =
        Robolectric.buildActivity(TeleprompterActivity::class.java).setup().get()

    @Test
    fun aRecorderThatWillNotStopSaysNothingWasSavedAndLeavesNoFile() {
        val activity = screen()
        val file = File(app().cacheDir, "half-written.mp4").apply { writeBytes(ByteArray(64)) }
        setField(activity, "recorder", StuckStopRecorder())
        setField(activity, "output", file)
        setField(activity, "recording", true)
        setField(activity, "startedAt", System.currentTimeMillis() - 2_000)

        call(activity, "stopRecording")
        idle(activity)

        assertEquals("nothing was saved", status(activity))
        assertFalse("the half-written file was left behind", file.exists())
        assertNull("the screen kept a recorder that will not stop",
            field<MediaRecorder?>(activity, "recorder"))
        assertNull("the screen kept a file that was never saved",
            field<File?>(activity, "output"))
        assertFalse("the screen still says it is recording",
            field<Boolean>(activity, "recording"))
        assertTrue("the screen is stuck mid-stop", !field<Boolean>(activity, "stopping"))
    }
}
