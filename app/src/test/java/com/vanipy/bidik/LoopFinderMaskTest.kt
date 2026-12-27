package com.vanipy.bidik

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The parts of LoopFinder.similarity that only a masked or malformed
 * pair of frames reaches: the band both grids skip, a mask that leaves
 * nothing to compare, and the shape guard. The scoring itself is
 * covered by LoopFinderTest.
 */
class LoopFinderMaskTest {

    private fun frame(
        timeMs: Long,
        fill: Byte,
        skipTopRows: Int = 0,
        skipBottomRows: Int = 0,
        w: Int = 4,
        h: Int = 6
    ) = LoopFinder.Frame(timeMs, w, h, ByteArray(w * h) { fill }, skipTopRows, skipBottomRows)

    @Test
    fun aBandBothFramesSkipIsLeftOutOfTheScore() {
        // Same pixels, one frame skips the top two rows and the other the
        // bottom two: the rows that remain are all identical, so the seam
        // is perfect even though the skipped rows differ in size.
        val a = frame(0, 20, skipTopRows = 2)
        val b = frame(100, 20, skipBottomRows = 2)
        assertEquals(1.0, LoopFinder.similarity(a, b), 1e-9)
    }

    @Test
    fun aMaskThatLeavesNoRowsScoresZeroRatherThanDividingByNothing() {
        val a = frame(0, 20, skipTopRows = 3, skipBottomRows = 3)
        val b = frame(100, 20, skipTopRows = 3, skipBottomRows = 3)
        assertEquals(0.0, LoopFinder.similarity(a, b), 1e-9)
    }

    @Test
    fun theTwoMasksAreCombinedByTakingTheWiderOneOnEachSide() {
        // a skips the top row, b skips the top two: the pair skips two.
        // a skips the bottom two, b none: the pair skips two. One row
        // stays, and it is the row where the two frames differ.
        val a = LoopFinder.Frame(0, 4, 6, ByteArray(24) { 20.toByte() }, skipTopRows = 1, skipBottomRows = 2)
        val b = LoopFinder.Frame(100, 4, 6, ByteArray(24) { 20.toByte() }, skipTopRows = 2, skipBottomRows = 0)
        b.luma[2 * 4 + 1] = 220.toByte()
        val seam = LoopFinder.similarity(a, b)
        assertTrue("seam $seam should be below 1.0", seam < 1.0)
        assertTrue("seam $seam should stay above 0.0", seam > 0.0)
    }

    @Test(expected = IllegalArgumentException::class)
    fun framesOfDifferentGridSizesAreRejected() {
        LoopFinder.similarity(frame(0, 20, w = 4, h = 6), frame(100, 20, w = 8, h = 6))
    }

    @Test(expected = IllegalArgumentException::class)
    fun framesOfTheSameWidthButDifferentHeightsAreRejected() {
        // The width check passes and the height check has to catch it: two
        // grids of the same width are not the same grid.
        LoopFinder.similarity(frame(0, 20, w = 4, h = 6), frame(100, 20, w = 4, h = 8))
    }

    @Test
    fun aGridWithNoColumnsScoresZeroRatherThanDividingByNothing() {
        // A frame with no columns has nothing to compare, which is the other
        // way the cell count reaches zero. It scores nothing rather than
        // dividing by it.
        val a = LoopFinder.Frame(0, 0, 6, ByteArray(0), 0, 0)
        val b = LoopFinder.Frame(100, 0, 6, ByteArray(0), 0, 0)
        assertEquals(0.0, LoopFinder.similarity(a, b), 1e-9)
    }

    @Test(expected = IllegalArgumentException::class)
    fun theWeightedScoreRejectsFramesOfDifferentGridSizes() {
        // The weighted score has the same shape guard as the plain one, and it
        // is the path every matching pass goes through.
        val weights = DoubleArray(24) { 1.0 / 24 }
        LoopFinder.similarity(frame(0, 20, w = 4, h = 6), frame(100, 20, w = 8, h = 6), weights)
    }

    @Test(expected = IllegalArgumentException::class)
    fun theWeightedScoreRejectsTheSameWidthWithDifferentHeights() {
        // Same width, different height: the width check passes and the height
        // check is the one that has to reject the pair.
        val weights = DoubleArray(24) { 1.0 / 24 }
        LoopFinder.similarity(frame(0, 20, w = 4, h = 6), frame(100, 20, w = 4, h = 8), weights)
    }
}
