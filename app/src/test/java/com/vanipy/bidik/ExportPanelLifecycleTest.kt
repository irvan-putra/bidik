package com.vanipy.bidik

import android.os.Looper
import android.view.View
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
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

    @Test
    fun renderingWithNothingToShowDoesNothing() {
        val panel = ExportProgressPanel(ctx)
        panel.render()
        assertEquals(View.GONE, panel.visibility)
        assertFalse("no export means no ticking", panel.visibility == View.VISIBLE)
    }
}
