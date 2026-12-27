package com.vanipy.bidik

import android.app.Application
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import java.io.File

/**
 * What the teleprompter screen says when a clip stops.
 *
 * Three ways out of a recording: the timer and the Stop button can both fire,
 * so a second stop must do nothing; a clip that produced no bytes must say so
 * rather than offer a file that cannot be played; and a clip with bytes must
 * name itself and point at the list. Only the middle of that had ever been
 * reached, and only through the screen going away.
 */
@RunWith(RobolectricTestRunner::class)
class TeleprompterStopTest {

    private fun app(): Application = ApplicationProvider.getApplicationContext()

    private fun <T> field(activity: TeleprompterActivity, name: String): T {
        val f = TeleprompterActivity::class.java.getDeclaredField(name)
        f.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        return f.get(activity) as T
    }

    private fun <T> setField(activity: TeleprompterActivity, name: String, value: T) {
        val f = TeleprompterActivity::class.java.getDeclaredField(name)
        f.isAccessible = true
        f.set(activity, value)
    }

    private fun screen(): TeleprompterActivity =
        Robolectric.buildActivity(TeleprompterActivity::class.java).setup().get()

    private fun stop(activity: TeleprompterActivity) {
        val m = TeleprompterActivity::class.java.getDeclaredMethod("stopRecording")
        m.isAccessible = true
        m.invoke(activity)
    }

    private fun status(activity: TeleprompterActivity): String =
        field<TextView>(activity, "statusLine").text.toString()

    /**
     * The phone's failure, in the shape the screen sees it: stop() throws
     * because no frame ever reached the encoder. Robolectric's recorder does
     * not throw, so the throw is the one thing this test supplies.
     */
    private class RecorderThatNeverReachedTheEncoder : android.media.MediaRecorder() {
        override fun stop() {
            throw IllegalStateException("no frame reached the encoder")
        }
    }

    private fun clip(name: String, bytes: Int): File {
        val dir = File(app().filesDir, "recordings").apply { mkdirs() }
        return File(dir, name).apply { writeBytes(ByteArray(bytes)) }
    }

    @Test
    fun aSecondStopDoesNothing() {
        val activity = screen()
        val before = status(activity)

        stop(activity)

        assertEquals("stopping when nothing is recording must change nothing", before, status(activity))
    }

    @Test
    fun aClipThatProducedNoBytesSaysNothingWasSaved() {
        val activity = screen()
        setField(activity, "recording", true)
        setField(activity, "recorder", null)
        setField(activity, "output", null)

        stop(activity)

        assertEquals("nothing was saved", status(activity))
    }

    @Test
    fun aClipWithBytesNamesItselfAndPointsAtTheList() {
        val activity = screen()
        setField(activity, "recording", true)
        setField(activity, "recorder", null)
        setField(activity, "output", clip("take.mp4", 128))

        stop(activity)

        assertTrue(
            "a saved clip must name itself: ${status(activity)}",
            status(activity).startsWith("saved take.mp4")
        )
        assertTrue(
            "a saved clip must say where it went: ${status(activity)}",
            status(activity).contains("list on the main screen")
        )
    }

    /**
     * A recorder that throws on stop, with a file already on disk: the take
     * never reached the encoder, so the file it was writing to is unplayable
     * and is removed rather than listed. The other side of this catch - no
     * file to remove - was the only one ever reached.
     */
    @Test
    fun aTakeWhoseRecorderThrowsIsRemovedRatherThanListed() {
        val activity = screen()
        val dead = clip("dead.mp4", 128)
        setField(activity, "recording", true)
        setField(activity, "recorder", RecorderThatNeverReachedTheEncoder())
        setField(activity, "output", dead)

        stop(activity)

        assertTrue("the unplayable take was left on disk", !dead.exists())
        assertEquals("nothing was saved", status(activity))
    }

    @Test
    fun leavingTheScreenEndsAClipThatIsRunning() {
        val controller = Robolectric.buildActivity(TeleprompterActivity::class.java).setup()
        val activity = controller.get()
        setField(activity, "recording", true)
        setField(activity, "recorder", null)
        setField(activity, "output", clip("take.mp4", 128))

        controller.pause().stop()

        assertTrue(
            "a clip must be kept when the screen goes away: ${status(activity)}",
            status(activity).startsWith("saved take.mp4")
        )
    }

}
