package com.vanipy.bidik

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Loop matching on synthetic frame sequences: a toggling block is a
 * exact 800ms recurrence; a static screen and a one-way change are not.
 * The bar-mask test shows a changing status-bar band cannot break or
 * fake a match when those rows are skipped.
 */
class LoopFinderTest {

    private val w = 8
    private val h = 6

    /** Grid filled with [fill], with a bright one-cell block at [blockCol]. */
    private fun frameAt(
        timeMs: Long,
        blockCol: Int,
        fill: Int = 20,
        topRowNoise: Int = 0,
        skipTopRows: Int = 0,
        skipBottomRows: Int = 0
    ): LoopFinder.Frame {
        val luma = ByteArray(w * h) { fill.toByte() }
        for (row in 1 until h - 1) {
            luma[row * w + blockCol] = 220.toByte()
        }
        if (topRowNoise != 0) {
            for (col in 0 until w) luma[col] = topRowNoise.toByte()
        }
        return LoopFinder.Frame(timeMs, w, h, luma, skipTopRows, skipBottomRows)
    }

    /**
     * Block walks 0,1,2,3 across the grid: a clean 800ms loop with no
     * repeated frame inside a period.
     */
    private fun periodic(frames: Int, skipTop: Int = 0, topNoise: Boolean = false): List<LoopFinder.Frame> =
        (0 until frames).map { k ->
            frameAt(
                k * 200L,
                blockCol = k % 4,
                topRowNoise = if (topNoise) (k * 37) % 255 else 0,
                skipTopRows = skipTop
            )
        }

    @Test
    fun findsTheTightestCycle() {
        val result = LoopFinder.find(periodic(25)) // 5s sampled at 200ms
        assertTrue("expected at least one loop candidate", result.candidates.isNotEmpty())
        val top = result.candidates.first()
        assertEquals(800L, top.endMs - top.startMs)
        assertTrue("seam ${top.seam} too low for an exact loop", top.seam >= 0.99)
        assertNull(result.bestEffort)
    }

    /**
     * A ping-pong animation crosses itself: the block passes the same
     * cell going opposite ways, so a 1200ms span of a 1600ms period
     * matches at its endpoints while the motion inside disagrees.
     * Endpoint coincidence must not outrank the true period (emulator
     * run 44676369302 ranked exactly such a span first).
     */
    @Test
    fun halfPeriodCrossingDoesNotBeatTheTruePeriod() {
        // Triangle positions over an 8-sample (1600ms) period.
        val pos = intArrayOf(0, 1, 2, 3, 4, 3, 2, 1)
        val frames = (0 until 30).map { k -> frameAt(k * 200L, blockCol = pos[k % 8]) }
        val result = LoopFinder.find(frames)
        assertTrue("expected loop candidates", result.candidates.isNotEmpty())
        val top = result.candidates.first()
        assertEquals(
            "candidates: " + result.candidates.joinToString { "${it.startMs}-${it.endMs}@${it.seam}" },
            1600L, top.endMs - top.startMs
        )
        assertTrue(
            "endpoint-coincidence 1200ms span must not qualify: " +
                result.candidates.joinToString { "${it.startMs}-${it.endMs}" },
            result.candidates.none { it.endMs - it.startMs == 1200L }
        )
    }

    /**
     * A two-cycle span can read a hair cleaner than one cycle (codec
     * noise grows with what happens between the endpoints, not at
     * them). Within seam noise the tightest single cycle must still
     * rank first - the exported GIF must not play the motion twice
     * (emulator run 44457037709 ranked 3150ms over the true 1400ms).
     */
    @Test
    fun singleCycleWinsOverTwoCyclesWithinSeamNoise() {
        val frames = periodic(25).toMutableList()
        // Dirty one endpoint cell of the (0, 800) pair by a single
        // luma step: its seam drops just below the spotless (0, 1600).
        val f800 = frames[4].luma
        f800[1 * w + 0] = 219.toByte()
        val result = LoopFinder.find(frames)
        assertTrue("expected loop candidates", result.candidates.isNotEmpty())
        val top = result.candidates.first()
        assertEquals(
            "candidates: " + result.candidates.joinToString { "${it.startMs}-${it.endMs}@${it.seam}" },
            800L, top.endMs - top.startMs
        )
    }

    /**
     * A single blinking cell on a static screen: one cell of 48 changes,
     * so a whole-grid mean stays under the motion gate and every seam
     * reads ~1.0. Motion weighting must still find the real 400ms
     * period instead of missing the loop or matching an arbitrary span.
     */
    @Test
    fun smallAnimatedRegionIsDetectedAtItsRealPeriod() {
        val frames = (0 until 30).map { k ->
            val luma = ByteArray(w * h) { 20 }
            if (k % 2 == 0) luma[3 * w + 5] = 220.toByte()
            LoopFinder.Frame(k * 200L, w, h, luma)
        }
        val result = LoopFinder.find(frames)
        assertTrue("expected the blinking cell's loop", result.candidates.isNotEmpty())
        val top = result.candidates.first()
        assertEquals(400L, top.endMs - top.startMs)
        assertTrue("seam ${top.seam} too low", top.seam >= 0.99)
    }

    /**
     * A slow small oscillation (below the motion gate per step) with a
     * single bright spike elsewhere: the spike is one-off codec-style
     * flicker and must not capture the weights, and the accumulated
     * drift must still register as motion so the real 1.6s period is
     * found.
     */
    @Test
    fun slowSmallRegionWinsOverOneOffSpike() {
        val frames = (0 until 30).map { k ->
            val luma = ByteArray(w * h) { 20 }
            // Triangle wave on two cells, 4 luma units per step (below
            // the motion gate per step), period 8.
            val phase = k % 8
            val v = 60 + (if (phase < 4) phase else 8 - phase) * 4
            luma[2 * w + 3] = v.toByte()
            luma[2 * w + 4] = v.toByte()
            if (k == 7) luma[0] = 200.toByte() // one-off spike
            LoopFinder.Frame(k * 200L, w, h, luma)
        }
        val result = LoopFinder.find(frames)
        assertTrue("expected the slow oscillation's loop", result.candidates.isNotEmpty())
        val top = result.candidates.first()
        assertEquals(1600L, top.endMs - top.startMs)
        assertTrue("seam ${top.seam} too low", top.seam >= 0.98)
    }

    @Test
    fun staticScreenIsNotALoop() {
        val frames = (0 until 25).map { k -> frameAt(k * 200L, blockCol = 0) }
        val result = LoopFinder.find(frames)
        assertTrue(result.candidates.isEmpty())
        // An identical match with no motion must not be offered as a guess.
        assertNull(result.bestEffort)
    }

    @Test
    fun monotonicChangeFindsNoCleanLoop() {
        val frames = (0 until 25).map { k ->
            frameAt(k * 200L, blockCol = 0, fill = 20 + k * 5)
        }
        val result = LoopFinder.find(frames)
        assertTrue(result.candidates.isEmpty())
    }

    /**
     * The blinking cell sits in a masked bar row: it must not count as
     * activity at all, so the screen reads as static and no loop is
     * found.
     */
    @Test
    fun maskedBarMotionIsNotActivity() {
        val frames = (0 until 30).map { k ->
            val luma = ByteArray(w * h) { 20 }
            if (k % 2 == 0) luma[5] = 220.toByte()
            LoopFinder.Frame(k * 200L, w, h, luma, skipTopRows = 1)
        }
        val result = LoopFinder.find(frames)
        assertTrue(result.candidates.isEmpty())
        assertNull(result.bestEffort)
    }

    @Test
    fun maskedBarRowsDoNotBreakTheMatch() {
        // The top row (a stand-in status bar) changes on every sample;
        // with those rows skipped the 800ms loop is found anyway.
        val masked = LoopFinder.find(periodic(25, skipTop = 1, topNoise = true))
        assertTrue(masked.candidates.isNotEmpty())
        assertEquals(800L, masked.candidates.first().let { it.endMs - it.startMs })
    }

    @Test
    fun nearMissIsOfferedAsBestEffort() {
        // The block returns every 800ms but the fill drifts on a cycle
        // that never realigns within the window: every return pose is
        // close yet below the strict seam threshold.
        val frames = (0 until 25).map { k ->
            frameAt(
                k * 200L,
                blockCol = k % 4,
                // Drift scaled above the activity floor so it counts as
                // real motion: the return poses stay close but never identical.
                fill = 20 + (k % 7) * 4
            )
        }
        val result = LoopFinder.find(frames, seamThreshold = 0.999)
        assertTrue(result.candidates.isEmpty())
        assertTrue("expected a best-effort guess", result.bestEffort != null)
    }

    @Test
    fun refinedAliasDoesNotOutrankTrueSeam() {
        // Emulator evidence (run 44669842490): a coarse top that only
        // looked seamless at 5 fps scored 0.88 when refined at 20 fps,
        // yet stayed first over true 0.9999 cycles. Re-ranking with the
        // refined score must drop it behind them.
        val alias = LoopFinder.Candidate(1800, 2200, 0.8801867789180363)
        val trueA = LoopFinder.Candidate(3400, 4800, 0.9999658251100004)
        val trueB = LoopFinder.Candidate(5000, 6400, 0.9999658251100004)
        val ranked = LoopFinder.rankCandidates(listOf(alias, trueA, trueB), 3)
        assertEquals(trueA, ranked[0])
        assertEquals(trueB, ranked[1])
        assertEquals(alias, ranked[2])
    }

    /**
     * The seam-continuation check must SEE the frames one step past the seam
     * before it can say the motion carries across it. This span ends on the
     * last frame of the sequence, so there is nothing after it: a check that
     * answers yes there is answering without evidence, and every span that
     * leaned on it was unproven (run 50663130781: the ping-pong crossing kept
     * a 1200ms span that way).
     */
    @Test
    fun theSeamContinuationNeedsEvidence() {
        val frames = (0 until 5).map { k -> frameAt(k * 200L, blockCol = k) }
        // Plain uniform weights on purpose: this test is about the check's
        // fall-through when it cannot see past the seam, not about how the
        // weights are derived (a block that visits a cell once has no density
        // to weigh, which is a different question).
        val weights = DoubleArray(frames[0].luma.size) { 1.0 / frames[0].luma.size }
        val seam = LoopFinder.similarity(frames[0], frames[4], weights)
        assertFalse(
            "a span with nothing after it cannot show the motion continues",
            LoopFinder.continuesAcrossSeam(frames, 0, 4, weights, seam)
        )
    }


    @Test
    fun aFrameWhoseLumaDoesNotMatchItsSizeIsRefused() {
        try {
            LoopFinder.Frame(0, w, h, ByteArray(w * h - 1))
            org.junit.Assert.fail("a grid that is not w*h must be refused")
        } catch (e: IllegalArgumentException) {
            assertNotNull("the refusal says something", e.message)
        }
    }

    @Test
    fun thePlainSeamScoreIsOneForIdenticalFramesAndLessForDifferentOnes() {
        val a = frameAt(0, 1)
        assertEquals(1.0, LoopFinder.seamScore(a, frameAt(100, 1)), 0.0001)
        val moved = LoopFinder.seamScore(a, frameAt(100, 3))
        assertTrue("a moved block must score below one: $moved", moved < 0.99)
    }

    @Test
    fun aMaskThatLeavesNoRowsScoresZero() {
        // Skipping every row leaves nothing to compare, which is not a match.
        val masked = frameAt(0, 1, skipTopRows = h, skipBottomRows = 0)
        assertEquals(0.0, LoopFinder.similarity(masked, frameAt(100, 1)), 0.0001)
        val weights = DoubleArray(w * h) { 1.0 / (w * h) }
        assertEquals(0.0, LoopFinder.similarity(masked, frameAt(100, 1), weights), 0.0001)
    }

    @Test
    fun activityAndSeamWeightsNeedAtLeastTwoFrames() {
        assertNull(LoopFinder.activityWeights(emptyList()))
        assertNull(LoopFinder.activityWeights(listOf(frameAt(0, 1))))
        assertNull(LoopFinder.seamWeights(emptyList()))
        assertNull(LoopFinder.seamWeights(listOf(frameAt(0, 1))))
    }

    @Test
    fun weightsForAFrameSequenceAreNormalisedToItsActivity() {
        val frames = periodic(16)
        val act = LoopFinder.activityWeights(frames)
        assertTrue(act != null)
        assertEquals(1.0, act!!.sum(), 0.0001)
        val seam = LoopFinder.seamWeights(frames)
        assertTrue(seam != null)
        assertEquals(1.0, seam!!.sum(), 0.0001)
    }

    @Test
    fun aMaskedSequenceHasNoWeights() {
        val frames = (0 until 8).map { frameAt(it * 50L, it % 4, skipTopRows = h) }
        assertNull(LoopFinder.activityWeights(frames))
        assertNull(LoopFinder.seamWeights(frames))
    }

    @Test
    fun aStillSequenceHasNothingToWeigh() {
        // Identical frames: every cell's range is zero, so there is no activity
        // to normalise. Both weight functions have to say so rather than divide
        // by a total that is not there.
        val still = (0 until 6).map { frameAt(it * 50L, blockCol = 2) }
        assertNull("a still sequence produced activity weights", LoopFinder.activityWeights(still))
        assertNull("a still sequence produced seam weights", LoopFinder.seamWeights(still))
    }

    @Test
    fun aSequenceWithNoRowsToCompareFindsNoLoop() {
        // The skip rows cover the grid, so the whole pass has nothing to match
        // and must answer no loop rather than guess one.
        val masked = (0 until 8).map { frameAt(it * 50L, it % 4, skipTopRows = h) }
        val result = LoopFinder.find(masked)

        assertTrue("a sequence with no rows to compare found a loop: ${result.candidates.size}",
            result.candidates.isEmpty())
        assertNull("a sequence with no rows to compare offered a best effort", result.bestEffort)
    }

    @Test
    fun aSpanLongerThanTheCeilingIsNotConsidered() {
        // Frames two seconds apart across forty seconds: the inner scan has to
        // stop at the 30s ceiling instead of walking to the end of the list, and
        // no candidate may be longer than that ceiling.
        val frames = (0 until 21).map { k -> frameAt(k * 2_000L, blockCol = k % 4) }
        val result = LoopFinder.find(frames)

        assertTrue(
            "a loop longer than the ceiling was accepted: " +
                result.candidates.joinToString { "${it.endMs - it.startMs}ms" },
            result.candidates.all { it.endMs - it.startMs <= 30_000L }
        )
    }

    @Test
    fun aSequenceTooShortToHoldAMinimumLoopOffersNoBestEffort() {
        // Six frames 50ms apart: the whole sequence is 250ms, shorter than the
        // 400ms minimum span, so no pair can qualify and there is no best
        // effort to fall back on.
        val frames = (0 until 6).map { k -> frameAt(k * 50L, blockCol = k % 2) }
        val result = LoopFinder.find(frames)

        assertTrue("a sequence with no span long enough found a loop", result.candidates.isEmpty())
        assertNull("a sequence with no span long enough offered a best effort", result.bestEffort)
    }

    @Test
    fun aTailSpanWithNoUsableEarlierStepIsNotProven() {
        // Frames 100ms apart, span from index 4 to the last index 5: nothing
        // sits after the end, and the step back lands between the endpoints
        // rather than before the start, so neither side can show the motion
        // carries across the seam.
        val frames = (0 until 6).map { k -> frameAt(k * 100L, blockCol = k % 2) }
        val weights = DoubleArray(frames[0].luma.size) { 1.0 / frames[0].luma.size }
        val seam = LoopFinder.similarity(frames[4], frames[5], weights)

        assertFalse(
            "a span with no usable step on either side cannot show a loop",
            LoopFinder.continuesAcrossSeam(frames, 4, 5, weights, seam)
        )
    }

    @Test
    fun aSpanWhoseEarlierStepLandsPastTheEndIsNotProven() {
        // Frames at 0, 100, 5000 and 5200ms: the span from index 1 to index 2
        // has nothing after its end, and the step back from the end lands on
        // the end itself rather than before the start, so the earlier sample
        // is not a step before the seam and the seam stays unproven.
        val times = longArrayOf(0L, 100L, 5_000L, 5_200L)
        val frames = times.mapIndexed { k, t -> frameAt(t, blockCol = k % 2) }
        val weights = DoubleArray(frames[0].luma.size) { 1.0 / frames[0].luma.size }
        val seam = LoopFinder.similarity(frames[1], frames[2], weights)

        assertFalse(
            "a step that lands on the end is not a step before the seam",
            LoopFinder.continuesAcrossSeam(frames, 1, 2, weights, seam)
        )
    }
}
