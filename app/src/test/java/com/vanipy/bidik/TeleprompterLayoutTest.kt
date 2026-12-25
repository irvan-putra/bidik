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
        assertEquals(28f, TeleprompterLayout.stepTextSize(26f, up = true), 0.001f)
        assertEquals(24f, TeleprompterLayout.stepTextSize(26f, up = false), 0.001f)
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
    fun theTextCanGoDownToANarrowColumn() {
        // He asked for smaller than the old 18sp floor: a left-edge column
        // needs it.
        assertTrue(TeleprompterLayout.MIN_TEXT_SP <= 12f)
        assertEquals(
            TeleprompterLayout.MIN_TEXT_SP,
            TeleprompterLayout.stepTextSize(11f, up = false),
            0.001f
        )
    }

    @Test
    fun theWidthCyclesThroughPresets() {
        assertEquals(60, TeleprompterLayout.nextWidthPercent(100))
        assertEquals(40, TeleprompterLayout.nextWidthPercent(60))
        assertEquals(100, TeleprompterLayout.nextWidthPercent(40))
        assertEquals(100, TeleprompterLayout.nextWidthPercent(12345))
    }

    @Test
    fun aNarrowBlockIsAShareOfTheFreeWidth() {
        assertEquals(800, TeleprompterLayout.widthPx(800, 100))
        assertEquals(480, TeleprompterLayout.widthPx(800, 60))
        assertEquals(320, TeleprompterLayout.widthPx(800, 40))
        assertTrue(TeleprompterLayout.widthPx(800, 0) >= 1)
    }

    @Test
    fun theCountdownSitsInTheUpperMiddleOfThePicture() {
        val top = TeleprompterLayout.countdownTop(12, 1080, 96, 1080, 12)
        assertEquals(12 + (1068 * 0.38f).toInt() - 48, top)
        assertTrue("top=$top", top > 12 && top + 96 < 1080)
    }

    @Test
    fun theCountdownIsAlwaysWhollyOnScreen() {
        val top = TeleprompterLayout.countdownTop(0, 200, 300, 300, 10)
        assertTrue("top=$top", top >= 10)
        val tight = TeleprompterLayout.countdownTop(0, 400, 200, 400, 10)
        assertTrue("top=$tight", tight + 200 <= 400)
    }

    @Test
    fun theCountdownNeverGrowsPastAFifthOfTheScreen() {
        assertEquals(200, TeleprompterLayout.countdownHeightPx(1000))
        assertEquals(0, TeleprompterLayout.countdownHeightPx(0))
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

    @Test
    fun theCountdownKeepsItsWantedSizeWhenTheScreenIsTallEnough() {
        // 96sp at density 2 is 192px; a fifth of 1200 is 240, so it fits.
        assertEquals(96f, TeleprompterLayout.countdownTextSp(1_200, 2f), 0.001f)
    }

    @Test
    fun theCountdownShrinksToAFifthOfAShortScreen() {
        // A fifth of 400 is 80px; at density 2 that is 40sp, not 96.
        assertEquals(40f, TeleprompterLayout.countdownTextSp(400, 2f), 0.001f)
    }
}
