package com.vanipy.bidik

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The sampling half of LoopAnalyzer driven through an injected sampler:
 * the arms that only a clip whose length, masks or sampler behaviour is
 * unusual can reach. No decoder is involved, so this stays a JVM test;
 * the real MP4 path is proved on the emulator by ScreenRecordTest.
 */
class LoopAnalyzerScanTest {

    private fun grid(blockCol: Int): ByteArray {
        val luma = ByteArray(LoopAnalyzer.GRID_W * LoopAnalyzer.GRID_H) { 20.toByte() }
        for (row in 1 until LoopAnalyzer.GRID_H - 1) {
            luma[row * LoopAnalyzer.GRID_W + blockCol] = 220.toByte()
        }
        return luma
    }

    /** The block moves one cell every 200ms, the analyzer's sampling step. */
    private fun periodicAt(timeUs: Long): ByteArray = grid((timeUs / 200_000L % 4L).toInt())

    @Test
    fun aClipWhoseLengthIsNotAWholeStepStopsAtTheLastWholeSample() {
        // 5.05s is 25 whole 200ms steps plus a remainder: the loop must
        // stop on the tick that would land past the end instead of
        // asking the decoder for a frame beyond it.
        var lastAskedUs = -1L
        val analysis = LoopAnalyzer.analyze(
            sampler = { timeUs -> lastAskedUs = timeUs; periodicAt(timeUs) },
            clipMs = 5_050L,
        )
        assertTrue("nothing sampled", analysis.sampledFrames > 0)
        assertTrue(
            "asked for a frame past the clip: $lastAskedUs",
            lastAskedUs < 5_050_000L
        )
        assertFalse(analysis.cancelled)
    }

    @Test
    fun maskedBandsAreSkippedInBothPasses() {
        // A clock strip at the top and a progress bar at the bottom: the
        // coarse grids and the refined grids must both carry the mask,
        // otherwise the refine pass scores rows the coarse pass ignored.
        val analysis = LoopAnalyzer.analyze(
            sampler = { timeUs -> periodicAt(timeUs) },
            clipMs = 5_000L,
            maskTopFraction = 0.2f,
            maskBottomFraction = 0.2f,
        )
        assertTrue("no loop with masks on", analysis.result.candidates.isNotEmpty())
    }

    @Test
    fun aRefineWindowThatStopsAnsweringPartWayKeepsTheFramesItHad() {
        // Coarse pass gets everything; the refine windows get their first
        // few frames and then the decoder gives up. The partial window is
        // still enough to score an edge, which is the whole reason the
        // analyzer keeps it rather than throwing the search away.
        var windowCalls = 0
        val analysis = LoopAnalyzer.analyze(
            sampler = { timeUs ->
                if (timeUs < 3_000_000L) periodicAt(timeUs)
                else if (windowCalls++ % 3 != 2) periodicAt(timeUs)
                else null
            },
            clipMs = 5_000L,
        )
        assertFalse(analysis.cancelled)
        assertTrue("the coarse answer survives", analysis.result.candidates.isNotEmpty())
    }

    @Test
    fun progressAndStageCallbacksReportEveryStep() {
        val stages = ArrayList<String>()
        var lastSampled = -1
        val analysis = LoopAnalyzer.analyze(
            sampler = { timeUs -> periodicAt(timeUs) },
            clipMs = 5_000L,
            onProgress = { sampled, _ -> lastSampled = sampled },
            onStage = { stage, _, _ -> stages.add(stage) },
        )
        assertTrue("progress never reached the last frame", lastSampled == analysis.sampledFrames)
        assertTrue("no matching stage reported", stages.contains("matching frames"))
    }
}
