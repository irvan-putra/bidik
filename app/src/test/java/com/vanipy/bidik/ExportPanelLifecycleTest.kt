package com.vanipy.bidik

import android.os.Looper
import android.view.View
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.time.Duration

/**
 * The panel's own life: it shows while an export runs, it keeps ticking between
 * frames, and it lets go of everything when the export ends.
 *
 * The tick and the stop path are the parts a screenshot cannot show. The panel
 * posts itself a delayed render so the clock keeps moving on a slow export; if
 * that loop is wrong the panel either stops updating or keeps a finished export
 * on screen and the screen awake with it.
 */
@RunWith(RobolectricTestRunner::class)
class ExportPanelLifecycleTest {

    private val ctx: android.content.Context = ApplicationProvider.getApplicationContext()

    private var now = 0L
    private fun progress() = ExportProgress("Re-encoding MP4") { now }

    @Test
    fun itStartsVisibleTicksAndGoesAwayWhenStopped() {
        val panel = ExportProgressPanel(ctx)
        assertEquals("a panel with nothing to show is hidden", View.GONE, panel.visibility)

        val p = progress()
        p.plan(listOf("re-encoding video frames"))
        p.advance()
        now = 1_000
        p.frames(10, 100)
        panel.start(p)
        assertEquals("an export on screen is visible", View.VISIBLE, panel.visibility)

        // The delayed tick renders again on its own: move the clock and let the
        // looper run it.
        now = 2_500
        // The panel's tick is 400 ms; give the looper a little more than one.
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(450))

        panel.stop()
        assertEquals("a stopped panel is hidden again", View.GONE, panel.visibility)
        // A second stop is safe: the callbacks are already gone.
        panel.stop()
        assertEquals(View.GONE, panel.visibility)
    }

    /** Every text the panel is showing, top to bottom. */
    private fun textsOf(panel: ExportProgressPanel): String {
        val out = StringBuilder()
        fun walk(v: View) {
            if (v is android.widget.TextView) out.append(v.text).append('|')
            if (v is android.view.ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i))
        }
        walk(panel)
        return out.toString()
    }

    /**
     * On screen, the tick keeps rendering on its own.
     *
     * The panel posts itself a delayed render, and a view that has never been
     * attached to a window queues that render and never runs it - which is why
     * the loop had never been measured. On screen, a progress that moves must
     * appear without anyone calling render.
     */
    @Test
    fun theTickKeepsRenderingWhileThePanelIsOnScreen() {
        val activity = Robolectric.buildActivity(android.app.Activity::class.java).setup().get()
        val panel = ExportProgressPanel(activity)
        activity.setContentView(panel)
        shadowOf(Looper.getMainLooper()).idle()

        val p = progress()
        p.plan(listOf("re-encoding video frames"))
        p.advance()
        now = 1_000
        p.frames(10, 100)
        panel.start(p)
        val before = textsOf(panel)

        // The work moves on, and only the tick is left to notice it.
        now = 2_500
        p.frames(90, 100)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(450))
        val after = textsOf(panel)

        assertTrue("the tick must render again: '$before' -> '$after'", before != after)
        assertTrue("the panel must still be on screen", panel.visibility == View.VISIBLE)

        // And a tick that lands after the export stopped renders nothing.
        panel.stop()
        val stopped = textsOf(panel)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(450))
        assertEquals("a stopped panel must not render again", stopped, textsOf(panel))
    }

    /**
     * Starting twice does not start a second loop.
     *
     * start() is called once per export, but the panel is also re-shown when a
     * second stage begins, and a second loop would double every render and keep
     * one of them alive after stop(). The panel keeps one loop and it still
     * renders.
     */
    @Test
    fun startingTwiceKeepsOneLoopThatStillRenders() {
        val activity = Robolectric.buildActivity(android.app.Activity::class.java).setup().get()
        val panel = ExportProgressPanel(activity)
        activity.setContentView(panel)
        shadowOf(Looper.getMainLooper()).idle()

        val p = progress()
        p.plan(listOf("re-encoding video frames"))
        p.advance()
        now = 1_000
        p.frames(10, 100)
        panel.start(p)
        panel.start(p)
        val before = textsOf(panel)

        now = 2_500
        p.frames(90, 100)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(450))
        val after = textsOf(panel)

        assertTrue("the single loop must still render: '$before' -> '$after'", before != after)
        panel.stop()
    }

    /**
     * Leaving the window stops the loop.
     *
     * A panel taken off screen must not keep posting renders: the export it was
     * showing is over, and a view holding the looper is a view that never goes
     * away.
     */
    @Test
    fun aPanelThatLeavesTheWindowStopsItsLoop() {
        val activity = Robolectric.buildActivity(android.app.Activity::class.java).setup().get()
        val panel = ExportProgressPanel(activity)
        activity.setContentView(panel)
        shadowOf(Looper.getMainLooper()).idle()

        val p = progress()
        p.plan(listOf("re-encoding video frames"))
        panel.start(p)
        val parent = panel.parent as android.view.ViewGroup
        parent.removeView(panel)
        val detached = textsOf(panel)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(900))

        assertEquals("a detached panel must not render again", detached, textsOf(panel))
        assertTrue("the panel must be off its parent", panel.parent == null)
    }

    @Test
    fun renderingWithNothingToShowDoesNothing() {
        val panel = ExportProgressPanel(ctx)
        panel.render()
        assertEquals(View.GONE, panel.visibility)
        assertFalse("no export means no ticking", panel.visibility == View.VISIBLE)
    }
}
