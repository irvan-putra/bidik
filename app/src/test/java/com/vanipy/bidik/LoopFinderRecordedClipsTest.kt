package com.vanipy.bidik

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Two real screen sequences, kept as the regression for the loop search's
 * worst failure so far.
 *
 * Both are 5fps 64x36 luma grids taken from clips the instrumented screen
 * recorder saved, so they carry the codec noise, the sampling grid and the
 * timing the app really sees - a synthetic sequence would miss exactly the
 * part that broke.
 *
 * - nonrepeating: run 50652287303. A black marker steps through six
 *   positions that never repeat, and the search reported
 *   "span=550-2650 seam=0.9397" - a confident loop on motion that visibly
 *   never returns. The cause was the cell weighting: it counted how many
 *   steps a cell moved, which favours compression noise over content, so
 *   two different pictures scored 0.94. This test must never pass by luck
 *   again: it fails on any candidate at all.
 * - periodic: run 50648393837. A marker cycling through four positions at
 *   400ms must still be found, at its real period, or the fix has traded a
 *   false positive for a false negative.
 */
class LoopFinderRecordedClipsTest {

    private companion object {
        // LoopAnalyzer.GRID_W / GRID_H; repeated here because LoopAnalyzer
        // pulls in Android classes that a JVM test must not load.
        const val GRID_W = 64
        const val GRID_H = 36
        const val STEP_MS = 200L
    }

    private fun frames(resource: String): List<LoopFinder.Frame> {
        val bytes = javaClass.classLoader!!.getResourceAsStream(resource)!!
            .use { it.readBytes() }
        val cells = GRID_W * GRID_H
        require(bytes.size % cells == 0) { "$resource is not whole frames" }
        return (0 until bytes.size / cells).map { k ->
            LoopFinder.Frame(
                k * STEP_MS,
                GRID_W,
                GRID_H,
                bytes.copyOfRange(k * cells, (k + 1) * cells)
            )
        }
    }

    @Test
    fun aScreenThatNeverRepeatsHasNoLoop() {
        val result = LoopFinder.find(frames("loopfinder/nonrepeating-64x36.raw"))
        assertTrue(
            "confident loop reported for a screen that never repeats: ${result.candidates}",
            result.candidates.isEmpty()
        )
        assertTrue(
            "best-effort guess ${result.bestEffort} should not be confident either",
            result.bestEffort == null || result.bestEffort!!.seam < 0.90
        )
    }

    /**
     * Run 50660519213, the shape that caught the first fix out: the marker
     * visits each position once and moves on, so every cell it covers changes
     * exactly once. A bar that wants two moving steps gives the whole marker
     * zero weight, the screen looks static, and two different pictures scored
     * 0.995.
     */
    @Test
    fun aMarkerThatMovesOnOncePerSpotIsStillNotALoop() {
        val result = LoopFinder.find(frames("loopfinder/nonrepeating-2-64x36.raw"))
        assertTrue(
            "confident loop reported for a screen that never repeats: ${result.candidates}",
            result.candidates.isEmpty()
        )
    }

    @Test
    fun aPeriodicScreenStillFindsItsLoop() {
        val result = LoopFinder.find(frames("loopfinder/periodic-64x36.raw"))
        assertFalse("no loop found in a periodic recording", result.candidates.isEmpty())
        val top = result.candidates.first()
        assertTrue("seam ${top.seam} too low for a periodic screen", top.seam >= 0.95)
        val span = top.endMs - top.startMs
        assertTrue("span $span ms is not near the 1600ms cycle", span in 1_200..2_000)
    }
}
