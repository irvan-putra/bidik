package com.vanipy.bidik

import android.Manifest
import android.app.Application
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
import java.time.Duration

/**
 * The screen's controls: hiding and showing them, the one-mode-at-a-time rule
 * between the script field and the overlay, the text size buttons, and the
 * idle microphone meter that the controls carry.
 *
 * These are the parts a finger and a glance reach, so they are asserted
 * through what the screen shows - which views are visible, what the labels say
 * - rather than through the fields behind them.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TeleprompterControlsTest {

    private fun app(): Application = ApplicationProvider.getApplicationContext()

    private fun <T> field(activity: TeleprompterActivity, name: String): T {
        val f = TeleprompterActivity::class.java.getDeclaredField(name)
        f.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        return f.get(activity) as T
    }

    private fun screen(vararg permissions: String): TeleprompterActivity {
        if (permissions.isNotEmpty()) shadowOf(app()).grantPermissions(*permissions)
        return Robolectric.buildActivity(TeleprompterActivity::class.java).setup().get()
    }

    private fun view(activity: TeleprompterActivity, name: String): View = field(activity, name)

    private fun hide(activity: TeleprompterActivity) {
        val m = TeleprompterActivity::class.java.getDeclaredMethod("hideControls")
        m.isAccessible = true
        m.invoke(activity)
    }

    @Test
    fun hidingTheControlsPutsTheHintUpAndTakesItAwayAgain() {
        val activity = screen()
        activity.showControls()

        hide(activity)

        assertTrue(activity.controlsAreHidden())
        assertEquals("the panel stayed up", View.GONE, view(activity, "panel").visibility)
        assertEquals("the hint did not appear", View.VISIBLE, view(activity, "hintText").visibility)

        // The hint is a passing word, not a permanent label.
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(2_600))
        assertEquals("the hint stayed on screen", View.GONE, view(activity, "hintText").visibility)
    }

    @Test
    fun showingTheControlsBringsThePanelBack() {
        val activity = screen()
        hide(activity)

        activity.showControls()

        assertFalse(activity.controlsAreHidden())
        assertEquals(View.VISIBLE, view(activity, "panel").visibility)
        assertEquals("the hint stayed up over the controls", View.GONE,
            view(activity, "hintText").visibility)
    }

    @Test
    fun editingShowsTheFieldAndHidesTheOverlay() {
        val activity = screen()

        activity.setEditing(true)

        assertEquals("the script field is not up for editing", View.VISIBLE,
            view(activity, "scriptField").visibility)
        assertEquals("the overlay stayed up over the field", View.GONE,
            view(activity, "promptScroll").visibility)
        assertEquals("Done", (view(activity, "editBtn") as TextView).text.toString())

        activity.setEditing(false)

        assertEquals(View.GONE, view(activity, "scriptField").visibility)
        assertEquals(View.VISIBLE, view(activity, "promptScroll").visibility)
        assertEquals("Script", (view(activity, "editBtn") as TextView).text.toString())
    }

    @Test
    fun theTextSizeButtonsStepAndAreKept() {
        val activity = screen()
        val start = field<Float>(activity, "textSizeSp")

        activity.changeTextSize(up = true)
        val bigger = field<Float>(activity, "textSizeSp")
        assertTrue("A+ did not make the script bigger: $start -> $bigger", bigger > start)
        assertEquals("the size was not applied to the script",
            bigger, (view(activity, "promptText") as TextView).textSize / activity.resources.displayMetrics.scaledDensity, 0.5f)

        activity.changeTextSize(up = false)
        val back = field<Float>(activity, "textSizeSp")
        assertTrue("A- did not make it smaller again: $bigger -> $back", back < bigger)
        assertEquals("the size was not kept for the next clip", back,
            TeleprompterScript.textSize(activity), 0.01f)
    }

    @Test
    fun theIdleMeterSaysWhyItCannotReadWithoutThePermission() {
        // No microphone grant: the meter must say what it needs rather than
        // showing a bar that is not reading anything.
        val activity = screen(Manifest.permission.CAMERA)

        val start = TeleprompterActivity::class.java.getDeclaredMethod("startIdleMeter")
        start.isAccessible = true
        start.invoke(activity)

        assertEquals("allow the microphone to see a level", activity.meterNoteForTest())
        assertFalse("the meter claims to be reading without the permission",
            activity.isMeterRunningForTest)
    }

    @Test
    fun theIdleMeterRunsAndStopsWithItsReason() {
        val activity = screen(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)

        val start = TeleprompterActivity::class.java.getDeclaredMethod("startIdleMeter")
        start.isAccessible = true
        start.invoke(activity)
        assertTrue("the meter did not start with the permission", activity.isMeterRunningForTest)

        val stop = TeleprompterActivity::class.java.getDeclaredMethod("stopIdleMeter", String::class.java)
        stop.isAccessible = true
        stop.invoke(activity, "check stopped - this take is recording")

        assertEquals("check stopped - this take is recording", activity.meterNoteForTest())
        assertFalse("the meter kept reading after the stop", activity.isMeterRunningForTest)
    }
}
