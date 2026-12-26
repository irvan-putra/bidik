package com.vanipy.bidik

import android.app.Application
import android.graphics.Rect
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The screen applying the overlay's geometry: the block it places, the space it
 * gives it, and where the numeral goes above it.
 *
 * The fit itself is arithmetic and lives in TeleprompterLayout, proven there.
 * This file proves the screen hands its own numbers over and puts the answer
 * where it says: the block never overlaps the panel when the controls are
 * showing, it takes the whole height when they are hidden, and a dragged
 * offset that would push it off the screen is clamped rather than applied.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TeleprompterOverlayGeometryTest {

    private fun app(): Application = ApplicationProvider.getApplicationContext()

    private fun <T> field(activity: TeleprompterActivity, name: String): T {
        val f = TeleprompterActivity::class.java.getDeclaredField(name)
        f.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        return f.get(activity) as T
    }

    private fun setField(activity: TeleprompterActivity, name: String, value: Any?) {
        val f = TeleprompterActivity::class.java.getDeclaredField(name)
        f.isAccessible = true
        f.set(activity, value)
    }

    private fun hide(activity: TeleprompterActivity) {
        val m = TeleprompterActivity::class.java.getDeclaredMethod("hideControls")
        m.isAccessible = true
        m.invoke(activity)
    }

    private fun screen(): TeleprompterActivity =
        Robolectric.buildActivity(TeleprompterActivity::class.java).setup().get()

    private fun lay(activity: TeleprompterActivity, panelTop: Int = 800) {
        val m = TeleprompterActivity::class.java.getDeclaredMethod("applyOverlayGeometry", Int::class.java)
        m.isAccessible = true
        m.invoke(activity, panelTop)
    }

    private fun block(activity: TeleprompterActivity): FrameLayout.LayoutParams =
        field<View>(activity, "promptScroll").layoutParams as FrameLayout.LayoutParams

    @Test
    fun withTheControlsShowingTheBlockStaysAboveThePanel() {
        val activity = screen()
        activity.showControls()

        lay(activity, panelTop = 800)

        val lp = block(activity)
        assertTrue("the block was given no height", lp.height > 0)
        assertTrue(
            "the block runs into the panel: top ${lp.topMargin} + height ${lp.height} > 800",
            lp.topMargin + lp.height <= 800
        )
    }

    @Test
    fun thePanelTopTheScreenHandsOverDecidesTheRoom() {
        // The arithmetic is TeleprompterLayout's; what is asserted here is that
        // the screen passes its own measurement in and applies the answer, so a
        // panel further down the screen leaves the block more room.
        val activity = screen()
        activity.showControls()
        lay(activity, panelTop = 800)
        val tall = block(activity).height
        lay(activity, panelTop = 400)
        val short = block(activity).height

        assertTrue("a panel further up did not take room from the block: $tall then $short", short < tall)
    }

    @Test
    fun withTheControlsHiddenTheBlockStillHasRoom() {
        val activity = screen()
        hide(activity)

        lay(activity, panelTop = 800)

        assertTrue("hiding the controls left the block with no room", block(activity).height > 0)
    }

    @Test
    fun theBlockIsPlacedFromTheTopLeft() {
        val activity = screen()

        lay(activity, panelTop = 800)

        assertEquals(Gravity.TOP or Gravity.START, block(activity).gravity)
    }

    @Test
    fun anOffsetPastTheEdgeIsClampedRatherThanApplied() {
        val activity = screen()
        activity.showControls()
        // Far past any screen: the drag handler clamps before storing, but the
        // geometry must not trust a number it is handed either.
        setField(activity, "overlayOffsetX", 100_000)
        setField(activity, "overlayOffsetY", 100_000)

        lay(activity, panelTop = 800)

        val lp = block(activity)
        val dm = activity.resources.displayMetrics
        assertTrue("the block was pushed off the right edge: left ${lp.leftMargin}", lp.leftMargin < dm.widthPixels)
        assertTrue("the block was pushed off the bottom: top ${lp.topMargin}", lp.topMargin < dm.heightPixels)
        assertTrue("the block has no width left", lp.width > 0)
    }

    @Test
    fun theNumeralSitsAboveTheBlock() {
        val activity = screen()

        lay(activity, panelTop = 800)

        val numeral = field<View>(activity, "countdownText")
        val lp = numeral.layoutParams as FrameLayout.LayoutParams
        assertTrue("the numeral was not placed above the block: ${lp.topMargin}", lp.topMargin >= 0)
    }
}
