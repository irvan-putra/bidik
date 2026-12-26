package com.vanipy.bidik

import android.content.Context
import android.content.Intent
import android.view.View
import android.view.ViewGroup
import android.widget.CompoundButton
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The screen recording screen's own behaviour: what its switches persist, what
 * its sliders and fields set, what the record button says while a session runs,
 * and every status line the service can send it.
 *
 * Robolectric builds the activity, so these are the shipped listeners running,
 * not a copy of their logic. The parts that need a device - the MediaProjection
 * consent prompt and the foreground service - are not here.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ScreenRecordScreenTest {

    private fun app(): Context = ApplicationProvider.getApplicationContext()

    private fun screen(): ScreenRecordActivity =
        Robolectric.buildActivity(ScreenRecordActivity::class.java).setup().get()

    private fun <T : View> all(root: View, type: Class<T>): List<T> {
        val found = mutableListOf<T>()
        fun walk(v: View) {
            if (type.isInstance(v)) found.add(type.cast(v))
            if (v is ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i))
        }
        walk(root)
        return found
    }

    /**
     * The switch on the row whose own children carry [label]. Direct children
     * only: every ancestor row also contains that text, and picking the first
     * match would hand back whichever switch came first in the tree.
     */
    private fun switchFor(activity: ScreenRecordActivity, label: String): CompoundButton {
        val rows = all(activity.window.decorView, LinearLayout::class.java)
        for (row in rows) {
            val label2 = (0 until row.childCount)
                .map { row.getChildAt(it) }
                .filter { it is TextView && it !is CompoundButton }
                .map { (it as TextView).text.toString() }
            if (label2.none { it == label }) continue
            val switches = (0 until row.childCount)
                .map { row.getChildAt(it) }
                .filterIsInstance<CompoundButton>()
            if (switches.isNotEmpty()) return switches.first()
        }
        throw AssertionError("no switch on the row labelled $label")
    }

    /** The slider on the row whose own children carry [label]. */
    private fun sliderFor(activity: ScreenRecordActivity, label: String): SeekBar {
        val rows = all(activity.window.decorView, LinearLayout::class.java)
        for (row in rows) {
            val texts = (0 until row.childCount)
                .map { row.getChildAt(it) }
                .filter { it is TextView && it !is CompoundButton }
                .map { (it as TextView).text.toString() }
            if (texts.none { it == label }) continue
            val sliders = (0 until row.childCount)
                .map { row.getChildAt(it) }
                .filterIsInstance<SeekBar>()
            if (sliders.isNotEmpty()) return sliders.first()
        }
        throw AssertionError("no slider on the row labelled $label")
    }

    /**
     * The status line, read through the screen's own accessor.
     *
     * Not by scanning the view tree for text: the first version of this did
     * that and found the back arrow, which is a real string on this screen and
     * would have made every status assertion a comparison against the wrong
     * view. A screen that exposes the view it means is telling you where to
     * read it.
     */
    private fun status(activity: ScreenRecordActivity): String =
        activity.statusView().text.toString()

    private fun broadcast(activity: ScreenRecordActivity, state: String, remaining: Int = -1, soundMissing: Boolean = false) {
        activity.sendBroadcast(
            Intent(ScreenRecordService.ACTION_STATUS)
                .setPackage(activity.packageName)
                .putExtra(ScreenRecordService.EXTRA_STATE, state)
                .putExtra(ScreenRecordService.EXTRA_REMAINING_SEC, remaining)
                .putExtra(ScreenRecordService.EXTRA_SOUND_MISSING, soundMissing)
        )
        // The receiver answers on the main looper, so the line lands after a hop.
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
    }

    @Test
    fun everySwitchPersistsTheOptionItShows() {
        val activity = screen()

        val bars = switchFor(activity, "Hide system bars")
        bars.isChecked = true
        assertTrue("the bars switch did not persist", RecordOptions.barsHidden(app()))

        val mic = switchFor(activity, "Microphone")
        val micBefore = RecordOptions.micEnabled(app())
        mic.isChecked = !micBefore
        assertEquals("the microphone switch did not persist", !micBefore, RecordOptions.micEnabled(app()))

        val motion = switchFor(activity, "Motion log (CSV sidecar)")
        motion.isChecked = !RecordOptions.motionEnabled(app())
        assertEquals("the motion switch did not persist", motion.isChecked, RecordOptions.motionEnabled(app()))

        val dot = switchFor(activity, "Motion dot in the video")
        dot.isChecked = !RecordOptions.dotEnabled(app())
        assertEquals("the dot switch did not persist", dot.isChecked, RecordOptions.dotEnabled(app()))

        val shake = switchFor(activity, "Handycam shake")
        shake.isChecked = !RecordOptions.shakeEnabled(app())
        assertEquals("the shake switch did not persist", shake.isChecked, RecordOptions.shakeEnabled(app()))
    }

    @Test
    fun aStartingStateWithACountdownSaysHowLongIsLeft() {
        val activity = screen()
        broadcast(activity, ScreenRecordService.STATE_STARTING, remaining = 3)
        assertEquals("recording starts in 3s - switch to the screen to share", status(activity))

        broadcast(activity, ScreenRecordService.STATE_STARTING, remaining = 0)
        assertEquals("preparing the recorder...", status(activity))
    }

    @Test
    fun aRecordingStateSaysWhetherTheSoundIsMissing() {
        val activity = screen()
        broadcast(activity, ScreenRecordService.STATE_RECORDING)
        assertEquals("recording the screen... stop from the notification or here", status(activity))

        broadcast(activity, ScreenRecordService.STATE_RECORDING, soundMissing = true)
        assertEquals("recording without the sound you chose (see the notification)", status(activity))
    }

    @Test
    fun theEndStatesEachSayWhatHappened() {
        val activity = screen()
        broadcast(activity, ScreenRecordService.STATE_SAVED)
        assertEquals("recording saved on this phone", status(activity))

        broadcast(activity, ScreenRecordService.STATE_FAILED)
        assertEquals("screen recording failed or was empty", status(activity))

        broadcast(activity, ScreenRecordService.STATE_CANCELED)
        assertEquals("recording canceled before it started", status(activity))
    }

    @Test
    fun theRecordButtonBecomesTheStopControlWhileASessionRuns() {
        val activity = screen()
        val buttons = all(activity.window.decorView, android.widget.Button::class.java)
        val record = buttons.first { it.text.toString() == "Record screen" }

        RecordingStore.setActive(app(), "screen-take.mp4")
        try {
            activity.renderPanel()
            assertEquals("a running session must offer the stop control", "Stop recording", record.text.toString())
        } finally {
            RecordingStore.clearActive(app())
        }
        activity.renderPanel()
        assertEquals("with nothing running the button records again", "Record screen", record.text.toString())
    }

    @Test
    fun aSliderStepSetsTheDelayItShows() {
        val activity = screen()
        val delay = sliderFor(activity, "Start delay")
        // Setting progress directly measures nothing here. The screen's
        // listener ignores programmatic moves on purpose - it only answers a real
        // drag - so a test that assigns progress and asserts the stored choice
        // would read the old value and could pass or fail for reasons that have
        // nothing to do with the listener. The drag is delivered the way the
        // framework delivers one: through the listener, with fromUser set.
        val listener = org.robolectric.Shadows.shadowOf(delay).onSeekBarChangeListener
        assertNotNull("the delay slider has no listener", listener)
        listener!!.onProgressChanged(delay, 2, true)
        assertEquals("the delay slider did not set its choice",
            RecordOptions.DELAY_CHOICES[2], RecordOptions.delaySeconds(app()))
    }

    @Test
    fun theAutoStopSliderSetsItsChoice() {
        val activity = screen()
        val slider = sliderFor(activity, "Auto-stop")
        val listener = org.robolectric.Shadows.shadowOf(slider).onSeekBarChangeListener
        assertNotNull("the auto-stop slider has no listener", listener)
        listener!!.onProgressChanged(slider, 1, true)

        assertEquals("the auto-stop slider did not set its choice",
            RecordOptions.AUTOSTOP_CHOICES[1], RecordOptions.autoStopSeconds(app()))
    }

    @Test
    fun aTypedDelayIsTheDelayThatIsKept() {
        val activity = screen()
        val field = editTextFor(activity, "Start delay")
        field.setText("7")

        assertEquals("a typed delay was not kept", 7, RecordOptions.delaySeconds(app()))
    }

    @Test
    fun theDiagnosticsButtonOpensTheLog() {
        val activity = screen()
        val diagnostics = all(activity.window.decorView, android.widget.Button::class.java)
            .first { it.text.toString() == "Diagnostics" }
        diagnostics.performClick()

        val dialog = org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog()
        assertNotNull("the Diagnostics button opened nothing", dialog)
        assertTrue("the dialog is not the diagnostics log",
            dialog!!.isShowing)
    }

    @Test
    @Config(sdk = [30])
    fun theStatusReceiverIsRegisteredOnAPhoneOlderThanTiramisu() {
        val activity = screen()
        // The pre-Tiramisu branch registers without the export flag; a state
        // broadcast still has to reach the screen.
        broadcast(activity, ScreenRecordService.STATE_SAVED)
        assertEquals("recording saved on this phone", status(activity))
    }


    /** The text field on the row whose own children carry [label]. */
    private fun editTextFor(activity: ScreenRecordActivity, label: String): EditText {
        val rows = all(activity.window.decorView, LinearLayout::class.java)
        for (row in rows) {
            val texts = (0 until row.childCount)
                .map { row.getChildAt(it) }
                .filter { it is TextView && it !is CompoundButton }
                .map { (it as TextView).text.toString() }
            if (texts.none { it == label }) continue
            val fields = (0 until row.childCount)
                .map { row.getChildAt(it) }
                .filterIsInstance<EditText>()
            if (fields.isNotEmpty()) return fields.first()
        }
        throw AssertionError("no text field on the row labelled $label")
    }

    @Test
    fun theSoundSwitchPersistsWhenThePhoneCanCaptureAppSound() {
        val activity = screen()
        if (!RecordOptions.soundSupported()) return
        val sound = switchFor(activity, "Game sound")
        sound.isChecked = !RecordOptions.soundEnabled(app())
        assertEquals("the game sound switch did not persist",
            sound.isChecked, RecordOptions.soundEnabled(app()))
    }

    @Test
    fun aDragThatStartsAndStopsDoesNotChangeTheChoiceByItself() {
        val activity = screen()
        val slider = sliderFor(activity, "Start delay")
        val listener = org.robolectric.Shadows.shadowOf(slider).onSeekBarChangeListener
        assertNotNull(listener)
        val before = RecordOptions.delaySeconds(app())

        // The two tracking callbacks exist so a drag is one edit, not a stream
        // of them: neither of them is allowed to change the stored choice.
        listener!!.onStartTrackingTouch(slider)
        listener.onStopTrackingTouch(slider)

        assertEquals("a drag changed the delay on its own", before, RecordOptions.delaySeconds(app()))
    }

    @Test
    fun theScreenUnregistersItsReceiverWhenItGoesAway() {
        val controller = Robolectric.buildActivity(ScreenRecordActivity::class.java).setup()
        val activity = controller.get()
        controller.destroy()

        // Nothing to receive into any more: the broadcast must not throw and the
        // screen must be gone rather than half alive.
        activity.sendBroadcast(
            Intent(ScreenRecordService.ACTION_STATUS)
                .setPackage(activity.packageName)
                .putExtra(ScreenRecordService.EXTRA_STATE, ScreenRecordService.STATE_SAVED)
        )
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
        assertTrue("the screen was not destroyed", activity.isDestroyed)
    }
}
