package com.vanipy.bidik

import android.view.View
import android.widget.TextView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner

/**
 * The red dot and the seconds left, which is the only thing on screen once the
 * controls are hidden and a clip is running.
 *
 * While the controls are away, a recording in progress has to stay unmistakable,
 * so the badge shows the seconds remaining. With the controls back, or with no
 * clip running, it goes away. Only the hidden badge had never been shown,
 * because nothing hid the controls and started a clip in the same test.
 */
@RunWith(RobolectricTestRunner::class)
class TeleprompterRecBadgeTest {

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

    private fun badge(activity: TeleprompterActivity, elapsedMs: Long) {
        val m = TeleprompterActivity::class.java.getDeclaredMethod("updateRecBadge", Long::class.javaPrimitiveType)
        m.isAccessible = true
        m.invoke(activity, elapsedMs)
    }

    @Test
    fun aRunningClipWithTheControlsAwayShowsTheSecondsLeft() {
        val activity = screen()
        setField(activity, "controlsHidden", true)
        setField(activity, "recording", true)

        badge(activity, 5_000L)

        val view = field<TextView>(activity, "recBadge")
        assertEquals("the badge must be on screen", View.VISIBLE, view.visibility)
        assertTrue(
            "the badge must count down: ${view.text}",
            view.text.toString().contains("s")
        )
    }

    @Test
    fun theBadgeGoesAwayWhenTheControlsComeBack() {
        val activity = screen()
        setField(activity, "controlsHidden", true)
        setField(activity, "recording", true)
        badge(activity, 5_000L)

        setField(activity, "controlsHidden", false)
        badge(activity, 6_000L)

        assertEquals(
            "with the controls back there is nothing to shout about",
            View.GONE, field<TextView>(activity, "recBadge").visibility
        )
    }

    @Test
    fun theBadgeGoesAwayWhenNoClipIsRunning() {
        val activity = screen()
        setField(activity, "controlsHidden", true)
        setField(activity, "recording", false)

        badge(activity, 5_000L)

        assertEquals(
            "with no clip running there is nothing to shout about",
            View.GONE, field<TextView>(activity, "recBadge").visibility
        )
    }
}
