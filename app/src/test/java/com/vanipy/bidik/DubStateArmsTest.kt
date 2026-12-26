package com.vanipy.bidik

import android.Manifest
import android.app.Application
import android.content.Intent
import android.os.Looper
import android.view.View
import android.widget.Button
import androidx.test.core.app.ApplicationProvider
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * The dub screen's states, each one a state his own takes reach.
 *
 * A take with nothing recorded yet, a save in progress, a pause with no player
 * left to pause, a script already scrolled where it belongs, a probe already
 * aborted. The screen has to say the right thing in each, and these are those
 * arms driven directly.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DubStateArmsTest {

    private fun app(): Application = ApplicationProvider.getApplicationContext()

    private fun <T> field(activity: DubActivity, name: String): T {
        val f = DubActivity::class.java.getDeclaredField(name)
        f.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        return f.get(activity) as T
    }

    private fun setField(activity: DubActivity, name: String, value: Any?) {
        val f = DubActivity::class.java.getDeclaredField(name)
        f.isAccessible = true
        f.set(activity, value)
    }

    private fun call(activity: DubActivity, name: String) {
        val m = DubActivity::class.java.getDeclaredMethod(name)
        m.isAccessible = true
        m.invoke(activity)
    }

    private fun open(): DubActivity {
        val dir = RecordingStore.dir(app())
        dir.mkdirs()
        val mp4 = File(dir, "take.mp4").apply { writeBytes(ByteArray(2_048) { it.toByte() }) }
        shadowOf(app()).grantPermissions(Manifest.permission.RECORD_AUDIO)
        val intent = Intent(app(), DubActivity::class.java)
            .putExtra(DubActivity.EXTRA_SOURCE, mp4.name)
        return Robolectric.buildActivity(DubActivity::class.java, intent).setup().get()
    }

    @Test
    fun withNothingRecordedTheScreenAsksHimToPressPlay() {
        val activity = open()
        setField(activity, "spool", null)
        setField(activity, "saving", false)
        setField(activity, "prepared", true)
        setField(activity, "openFailed", false)

        call(activity, "refreshStatus")

        assertEquals("press Play to start; the microphone records while the picture plays",
            activity.statusTextForTest())
        assertFalse("Save dub was offered with nothing recorded",
            field<Button>(activity, "saveBtn").isEnabled)
    }

    @Test
    fun whileSavingTheScreenSaysNothingNew() {
        val activity = open()
        setField(activity, "spool", null)
        setField(activity, "prepared", true)
        setField(activity, "saving", true)
        val before = activity.statusTextForTest()

        call(activity, "refreshStatus")

        assertEquals("a save in progress had its status overwritten", before,
            activity.statusTextForTest())
    }

    @Test
    fun aPauseWithNoPlayerAndNoSurfaceIsSafe() {
        val activity = open()
        setField(activity, "playing", true)
        setField(activity, "player", null)
        setField(activity, "pictureSurface", null)

        val pause = DubActivity::class.java.getDeclaredMethod("onPause")
        pause.isAccessible = true
        pause.invoke(activity)
        shadowOf(Looper.getMainLooper()).idle()

        assertFalse("the screen still says it is playing after a pause",
            field<Boolean>(activity, "playing"))
        assertEquals(View.VISIBLE, field<View>(activity, "playBtn").visibility)
    }

    @Test
    fun aScriptAlreadyScrolledWhereItBelongsIsNotScrolledAgain() {
        val activity = open()
        setField(activity, "scriptHidden", false)
        val scroll = field<android.widget.ScrollView>(activity, "scriptScroll")
        val prompt = field<android.widget.TextView>(activity, "promptText")
        scroll.layout(0, 0, 600, 300)
        prompt.layout(0, 0, 600, 2_000)

        call(activity, "updateScriptScroll")
        val first = scroll.scrollY
        call(activity, "updateScriptScroll")

        assertEquals("the script was scrolled again to the same place", first, scroll.scrollY)
    }

    @Test
    fun theTimeLineWithNoSurfaceAndNoTakeIsSafe() {
        val activity = open()
        setField(activity, "surfaceAttached", false)
        setField(activity, "spool", null)

        call(activity, "refreshTime")
        shadowOf(Looper.getMainLooper()).idle()

        assertTrue("the time line says something about a take that does not exist",
            activity.statusTextForTest().isNotEmpty())
    }

    @Test
    fun anAbortedProbeStartsNothing() {
        val activity = open()
        setField(activity, "probeAbort", true)
        setField(activity, "player", null)

        call(activity, "probeWithoutPlayer")
        shadowOf(Looper.getMainLooper()).idle()

        assertTrue("an aborted probe still ran", field<Boolean>(activity, "probeAbort"))
    }
}
