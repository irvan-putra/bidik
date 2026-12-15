package com.vanipy.bidik

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The overlay geometry: what 0.1.20 got wrong was a fixed share of the screen
 * for the overlay, which in landscape ran down over the controls and drew the
 * script behind the text field and the status line.
 */
class TeleprompterLayoutTest {

    @Test
    fun theTextSizeStepsInBothDirections() {
        assertEquals(30f, TeleprompterLayout.stepTextSize(26f, up = true), 0.001f)
        assertEquals(22f, TeleprompterLayout.stepTextSize(26f, up = false), 0.001f)
    }

    @Test
    fun theTextSizeStaysReadableAtBothEnds() {
        assertEquals(
            TeleprompterLayout.MAX_TEXT_SP,
            TeleprompterLayout.stepTextSize(TeleprompterLayout.MAX_TEXT_SP, up = true),
            0.001f
        )
        assertEquals(
            TeleprompterLayout.MIN_TEXT_SP,
            TeleprompterLayout.stepTextSize(TeleprompterLayout.MIN_TEXT_SP, up = false),
            0.001f
        )
    }

    @Test
    fun theOverlayNeverFillsTheWholeFreeSpace() {
        val height = TeleprompterLayout.overlayHeight(1000)
        assertTrue("height=$height", height in 1 until 1000)
    }

    @Test
    fun aTinyFreeSpaceStillGivesAHeight() {
        assertEquals(0, TeleprompterLayout.overlayHeight(0))
        assertTrue(TeleprompterLayout.overlayHeight(10) >= 0)
    }

    @Test
    fun theHomePositionIsUnchanged() {
        assertEquals(0 to 0, TeleprompterLayout.clampOffset(0, 0, 800, 300, 800, 600))
    }

    @Test
    fun aDragStaysInsideTheFreeArea() {
        // The overlay is 800x300 in an 800x600 area: it cannot move sideways
        // at all, and only 300px down.
        assertEquals(0 to 300, TeleprompterLayout.clampOffset(500, 900, 800, 300, 800, 600))
        assertEquals(0 to 0, TeleprompterLayout.clampOffset(-50, -80, 800, 300, 800, 600))
    }

    @Test
    fun aSmallOverlayCanMoveAnywhereInside() {
        assertEquals(100 to 200, TeleprompterLayout.clampOffset(100, 200, 400, 200, 800, 600))
        assertEquals(400 to 400, TeleprompterLayout.clampOffset(9999, 9999, 400, 200, 800, 600))
    }

    @Test
    fun anOverlayBiggerThanItsSpaceIsPinnedToTheCorner() {
        assertEquals(0 to 0, TeleprompterLayout.clampOffset(120, 120, 900, 700, 800, 600))
    }
}
