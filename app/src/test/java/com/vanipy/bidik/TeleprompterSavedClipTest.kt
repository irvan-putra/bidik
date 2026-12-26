package com.vanipy.bidik

import android.app.Application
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
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.time.Duration

/**
 * The clip that is kept: the screen's own words when a take has bytes in it,
 * and the flash that says so over the preview.
 *
 * A JVM cannot encode an MP4, so the recording tests cover the take that saves
 * nothing. This one puts bytes in the file the screen is about to stop, which
 * is what a real recorder leaves behind, and checks what the screen says and
 * shows afterwards. The recorder itself is Robolectric's.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TeleprompterSavedClipTest {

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

    private fun screen(): TeleprompterActivity =
        Robolectric.buildActivity(TeleprompterActivity::class.java).setup().get()

    /** A take that is about to be stopped, with a file that has something in it. */
    private fun recordingWithBytes(activity: TeleprompterActivity): File {
        val file = File(app().cacheDir, "bidik-test-clip.mp4")
        file.writeBytes(ByteArray(2_048) { 7 })
        setField(activity, "recording", true)
        setField(activity, "recorder", MediaRecorder())
        setField(activity, "output", file)
        setField(activity, "startedAt", System.currentTimeMillis() - 5_000L)
        return file
    }

    private fun stop(activity: TeleprompterActivity) {
        val m = TeleprompterActivity::class.java.getDeclaredMethod("stopRecording")
        m.isAccessible = true
        m.invoke(activity)
    }

    @Test
    fun aClipWithBytesSaysWhereItWent() {
        val activity = screen()
        val file = recordingWithBytes(activity)

        stop(activity)

        val said = field<TextView>(activity, "statusLine").text.toString()
        assertTrue("the screen did not say it saved: $said", said.startsWith("saved "))
        assertTrue("the file name is missing from what it said: $said", said.contains(file.name))
        assertFalse("a saved clip was deleted", !file.exists())
        assertFalse("the screen is still recording", field<Boolean>(activity, "recording"))
        assertEquals("the clip was not cleared from the screen", null, field<Any?>(activity, "output"))
    }

    @Test
    fun aSavedClipFlashesOverThePreviewAndThenGoesQuiet() {
        val activity = screen()
        recordingWithBytes(activity)

        stop(activity)

        val flash = field<TextView>(activity, "countdownText")
        assertEquals("saved", flash.text.toString())
        assertEquals("the flash is not showing", View.VISIBLE, flash.visibility)

        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(2_000))
        assertEquals("the flash stayed on screen", View.GONE, flash.visibility)
    }

    @Test
    fun stoppingASavedClipTwiceKeepsTheFile() {
        val activity = screen()
        val file = recordingWithBytes(activity)

        stop(activity)
        stop(activity)

        assertTrue("a second stop removed the saved clip", file.exists())
    }
}
