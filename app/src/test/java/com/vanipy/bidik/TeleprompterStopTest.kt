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
