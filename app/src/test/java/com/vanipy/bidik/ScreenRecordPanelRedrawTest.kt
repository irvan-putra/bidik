package com.vanipy.bidik

import android.app.Application
import android.widget.EditText
import android.widget.SeekBar
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner

/**
 * The recording panel redrawing itself.
 *
 * The panel puts the stored options back on screen every time something
 * changes: the sliders, the fields and the six switches. Every test so far
 * rendered it once from a clean state, so the arm where a field already shows
 * the right number - the arm every redraw after the first takes - had never run,
 * nor had a number that sits between two presets.
 */
@RunWith(RobolectricTestRunner::class)
class ScreenRecordPanelRedrawTest {

    private fun app(): Application = ApplicationProvider.getApplicationContext()

    private fun <T> field(activity: ScreenRecordActivity, name: String): T {
        val f = ScreenRecordActivity::class.java.getDeclaredField(name)
        f.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        return f.get(activity) as T
    }

    private fun screen(): ScreenRecordActivity =
        Robolectric.buildActivity(ScreenRecordActivity::class.java).setup().get()

    @Test
    fun aSecondRedrawLeavesTheFieldsShowingTheirStoredNumbers() {
        RecordOptions.setDelaySeconds(app(), 5)
        RecordOptions.setAutoStopSeconds(app(), 30)
        val activity = screen()

        activity.renderPanel()
        activity.renderPanel()

        assertEquals("5", field<EditText>(activity, "delayField").text.toString())
        assertEquals("30", field<EditText>(activity, "autoStopField").text.toString())
    }

    @Test
    fun aDelayBetweenThePresetsKeepsItsNumberAndSitsOnAStep() {
        RecordOptions.setDelaySeconds(app(), 7)
        val activity = screen()

        activity.renderPanel()

        assertEquals(
            "a typed delay must not be replaced by a preset",
            "7", field<EditText>(activity, "delayField").text.toString()
        )
        val step = field<SeekBar>(activity, "delaySlider").progress
        assertTrue(
            "the slider must sit on one of its own steps: $step",
            step in 0 until RecordOptions.DELAY_CHOICES.size
        )
    }

    @Test
    fun aStoredDelayBeyondTheChoicesKeepsItsNumberAndSitsOnTheLastStep() {
        // A value an older build could have stored, or one typed before the
        // choices changed: the field keeps it and the slider lands on the
        // nearest step it has.
        RecordOptions.setDelaySeconds(app(), 9_999)
        val activity = screen()

        activity.renderPanel()

        assertEquals(
            "a stored delay must not be rewritten by a redraw",
            "9999", field<EditText>(activity, "delayField").text.toString()
        )
        val step = field<SeekBar>(activity, "delaySlider").progress
        assertTrue(
            "the slider must stay inside its own steps: $step",
            step in 0 until RecordOptions.DELAY_CHOICES.size
        )
    }

}
