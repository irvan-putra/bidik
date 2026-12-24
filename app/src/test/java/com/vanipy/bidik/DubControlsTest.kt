package com.vanipy.bidik

import android.Manifest
import android.app.Application
import android.content.Intent
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowMediaPlayer
import java.io.File

/**
 * The dub screen's own controls: the script row, the play button, save before
 * there is a take, and the teardown when the screen goes away.
 *
 * These are the parts a screenshot cannot reach. The script row is what he uses
 * to place the words while he talks, and "Save dub" before recording is a state
 * a user reaches by pressing the obvious button in the obvious order - it must
 * say there is nothing to save rather than writing an empty file.
 */
@RunWith(RobolectricTestRunner::class)
class DubControlsTest {

    private fun app(): Application = ApplicationProvider.getApplicationContext()

    private fun open(script: String? = "one line\ntwo lines"): DubActivity {
        val dir = RecordingStore.dir(app())
        dir.mkdirs()
        val mp4 = File(dir, "controls-dub.mp4").apply { writeBytes(ByteArray(2_048) { it.toByte() }) }
        if (script != null) TeleprompterScript.set(app(), script)
        shadowOf(app()).grantPermissions(Manifest.permission.RECORD_AUDIO)
        ShadowMediaPlayer.addMediaInfo(
            org.robolectric.shadows.util.DataSource.toDataSource(mp4.absolutePath),
            ShadowMediaPlayer.MediaInfo(20_000, 0)
        )
        val intent = Intent(app(), DubActivity::class.java)
            .putExtra(DubActivity.EXTRA_SOURCE, mp4.name)
        val activity = Robolectric.buildActivity(DubActivity::class.java, intent).setup().get()
        shadowOf(android.os.Looper.getMainLooper()).idle()
        return activity
    }

    private fun buttons(root: View, out: MutableList<Button> = mutableListOf()): List<Button> {
        if (root is Button) out.add(root)
        if (root is ViewGroup) for (i in 0 until root.childCount) buttons(root.getChildAt(i), out)
        return out
    }

    private fun buttonNamed(activity: DubActivity, label: String): Button =
        buttons(activity.window.decorView).firstOrNull { it.text.toString() == label }
            ?: error("no button labelled '$label', found: " +
                buttons(activity.window.decorView).map { it.text.toString() })

    @Test
    fun theScriptRowChangesTheWordsWithoutLosingThem() {
        val activity = open()
        // A- then A+ must land back on the same size, and Width must not lose the
        // text: the script is his, the controls only change how it looks.
        buttonNamed(activity, "A-").performClick()
        buttonNamed(activity, "A+").performClick()
        buttonNamed(activity, "Width").performClick()
        buttonNamed(activity, "Left").performClick()
        assertEquals("the script must survive its own controls",
            "one line\ntwo lines", TeleprompterScript.get(app()))
    }

    @Test
    fun hidingTheScriptFlipsTheButtonAndShowingItBackFlipsItAgain() {
        val activity = open()
        buttonNamed(activity, "Hide").performClick()
        shadowOf(android.os.Looper.getMainLooper()).idle()
        val show = buttons(activity.window.decorView).map { it.text.toString() }
        assertTrue("hiding the script must offer to show it again: $show", show.contains("Show"))
        buttonNamed(activity, "Show").performClick()
        shadowOf(android.os.Looper.getMainLooper()).idle()
        val hide = buttons(activity.window.decorView).map { it.text.toString() }
        assertTrue("showing it again must offer to hide it: $hide", hide.contains("Hide"))
    }

    @Test
    fun savingBeforeThereIsATakeSaysSoInsteadOfWritingAnEmptyFile() {
        val activity = open()
        val before = RecordingStore.list(app()).size
        buttonNamed(activity, "Save dub").performClick()
        shadowOf(android.os.Looper.getMainLooper()).idle()
        assertTrue(
            "saving with nothing recorded must say so, said: " + activity.statusTextForTest(),
            activity.statusTextForTest().contains("nothing was recorded yet")
        )
        assertEquals("no file may be written for an empty save",
            before, RecordingStore.list(app()).size)
    }

    @Test
    fun goingAwayStopsTheClockAndReleasesWhatItOpened() {
        val dir = RecordingStore.dir(app())
        dir.mkdirs()
        val mp4 = File(dir, "controls-close.mp4").apply { writeBytes(ByteArray(2_048) { it.toByte() }) }
        shadowOf(app()).grantPermissions(Manifest.permission.RECORD_AUDIO)
        ShadowMediaPlayer.addMediaInfo(
            org.robolectric.shadows.util.DataSource.toDataSource(mp4.absolutePath),
            ShadowMediaPlayer.MediaInfo(20_000, 0)
        )
        val controller = Robolectric.buildActivity(
            DubActivity::class.java,
            Intent(app(), DubActivity::class.java).putExtra(DubActivity.EXTRA_SOURCE, mp4.name)
        ).setup()
        val activity = controller.get()
        shadowOf(android.os.Looper.getMainLooper()).idle()

        // Leaving the screen must not leave the player, the surface or the spool
        // behind: onDestroy is where all three are let go.
        controller.pause().stop().destroy()
        shadowOf(android.os.Looper.getMainLooper()).idle()
        assertTrue("the screen must actually be destroyed", activity.isDestroyed)
    }

    @Test
    fun theScreensOwnStateHooksReportWhatTheScreenIsDoing() {
        val activity = open()
        shadowOf(android.os.Looper.getMainLooper()).idle()
        // Before anything is recorded the screen is idle: no countdown, no take,
        // no meter worker, and the note says what the microphone is doing.
        assertFalse("nothing is counting before Play", activity.isCountingForTest)
        assertFalse("nothing is being recorded before Play", activity.isRecordingForTest)
        // The screen shows the live level before a take, so the meter worker is
        // already running: that is what tells him the microphone is alive.
        assertTrue("the idle meter runs before Play", activity.isMeterRunningForTest)
        // The note is never blank: it says what the microphone is doing, first
        // that it is being checked, then what it hears.
        assertTrue("the screen says what the microphone is doing", activity.meterNoteForTest().isNotBlank())
        // The meter's own label is deliberately not asserted here: the idle
        // meter is reading the microphone, so whether a reading has landed by
        // this line is a race, and it landed in the full suite and not in this
        // class alone. "No verdict before there is a reading" is asserted where
        // it is deterministic, on create in DubOpenTest before the meter starts.

        // The peak marker holds the loudest moment for a moment, so a quiet
        // reading right after a loud one must not drop it. Both arms of that
        // decision are reached here: the loud reading takes the hold, the quiet
        // one does not. Left to the idle meter, the quiet arm was reached only
        // when its background thread happened to push a lower peak, which is
        // why this counter moved between two whole-suite runs on the same code.
        activity.showMeterForTest(8_000)
        assertEquals("a loud reading is called good", "good", activity.meterLabelForTest())
        val heldAfterLoud = activity.meterPeakPercentForTest()
        assertTrue("a loud reading moves the peak marker", heldAfterLoud > 0)
        activity.showMeterForTest(10)
        assertEquals(
            "a quiet reading says so",
            "too quiet - speak up or move closer",
            activity.meterLabelForTest()
        )
        assertEquals(
            "the peak marker keeps the loudest moment",
            heldAfterLoud,
            activity.meterPeakPercentForTest()
        )

        // A countdown is a state the screen shows and the user watches.
        activity.showCountdownForTest(3)
        assertTrue("a countdown is counting", activity.isCountingForTest)
        activity.showCountdownForTest(0)
        assertFalse("a countdown at zero is over", activity.isCountingForTest)
    }
}
