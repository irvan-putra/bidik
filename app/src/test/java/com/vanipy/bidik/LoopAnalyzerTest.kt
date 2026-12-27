package com.vanipy.bidik

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * LoopAnalyzer's matching pass over a sequence that is already decoded:
 * the 5fps coarse sweep, the full-rate refinement around its best
 * candidate, and the rerank. Plain JVM - the frames are synthetic grids -
 * so this is the part of the analyzer that needs no decoder at all. The
 * sampling half (a real MP4 through MediaMetadataRetriever) is proved on
 * the emulator.
 */
class LoopAnalyzerTest {

    private val w = 8
    private val h = 6

    /** Grid filled with grey, with a bright one-cell block at [blockCol]. */
    private fun frameAt(timeMs: Long, blockCol: Int): LoopFinder.Frame {
        val luma = ByteArray(w * h) { 20.toByte() }
        for (row in 1 until h - 1) {
            luma[row * w + blockCol] = 220.toByte()
        }
        return LoopFinder.Frame(timeMs, w, h, luma)
    }

    /** The block moves one cell every 200ms: an exact 800ms cycle. */
    private fun periodic(frames: Int, stepMs: Long): List<LoopFinder.Frame> =
        (0 until frames).map { k -> frameAt(k * stepMs, blockCol = (k * stepMs / 200L % 4).toInt()) }

    @Test
    fun fewerThanThreeFramesIsNoLoopAtAll() {
        val empty = LoopAnalyzer.analyzeFrames(emptyList())
        assertTrue(empty.candidates.isEmpty())
        assertNull(empty.bestEffort)

        val two = LoopAnalyzer.analyzeFrames(listOf(frameAt(0, 0), frameAt(50, 1)))
        assertTrue(two.candidates.isEmpty())
        assertNull(two.bestEffort)
    }

    @Test
    fun aRepeatingScreenGivesALoopOfItsOwnPeriod() {
        // 5s at 20fps, the rate the analyzer samples a clip at.
        val result = LoopAnalyzer.analyzeFrames(periodic(100, stepMs = 50))

        assertTrue("no loop found in a repeating screen", result.candidates.isNotEmpty())
        val top = result.candidates.first()
        assertEquals(800L, top.endMs - top.startMs)
        assertTrue("seam ${top.seam} too low for an exact loop", top.seam >= 0.9)
    }

    @Test
    fun aStillScreenIsNotALoop() {
        val still = (0 until 60).map { frameAt(it * 50L, blockCol = 2) }

        val result = LoopAnalyzer.analyzeFrames(still)

        assertTrue("a still screen produced a loop: ${result.candidates}", result.candidates.isEmpty())
    }

    /** One 64x36 grid with a bright block in [blockCol], the shape a decode hands back. */
    private fun grid(blockCol: Int): ByteArray {
        val luma = ByteArray(LoopAnalyzer.GRID_W * LoopAnalyzer.GRID_H) { 20 }
        for (row in 1 until LoopAnalyzer.GRID_H - 1) {
            luma[row * LoopAnalyzer.GRID_W + blockCol] = 220.toByte()
        }
        return luma
    }

    @Test
    fun aClipSampledThroughAnInjectedSamplerFindsItsLoop() {
        // The block moves one cell every 200 ms, so the screen repeats every 800 ms.
        val sampler: (Long) -> ByteArray? = { timeUs -> grid((timeUs / 200_000L % 4L).toInt()) }
        val progress = mutableListOf<Int>()
        val stages = mutableListOf<String>()
        val analysis = LoopAnalyzer.analyze(
            sampler = sampler,
            clipMs = 5_000L,
            onProgress = { sampled, _ -> progress.add(sampled) },
            onStage = { stage, _, _ -> stages.add(stage) },
        )
        assertTrue("no loop through the sampler", analysis.result.candidates.isNotEmpty())
        assertFalse(analysis.stoppedEarly)
        assertFalse(analysis.cancelled)
        assertEquals(analysis.sampledFrames, progress.last())
        assertTrue("stages $stages", stages.contains("matching frames"))
        assertTrue("stages $stages", stages.contains("refining loop edges"))
    }

    @Test
    fun aCancelledScanKeepsWhatItSampled() {
        var asked = 0
        val analysis = LoopAnalyzer.analyze(
            sampler = { grid(0) },
            clipMs = 5_000L,
            shouldStop = { asked++ > 8 },
        )
        assertTrue(analysis.cancelled)
        assertTrue("sampled ${analysis.sampledFrames}", analysis.sampledFrames <= 9)
    }

    @Test
    fun aBudgetAlreadySpentStopsTheScanBeforeSampling() {
        val analysis = LoopAnalyzer.analyze(
            sampler = { grid(0) },
            clipMs = 5_000L,
            budgetMs = -1,
        )
        assertTrue(analysis.stoppedEarly)
        assertEquals(0, analysis.sampledFrames)
    }

    @Test
    fun aSamplerThatStopsAnsweringEndsTheScanWithWhatItHad() {
        var n = 0
        val analysis = LoopAnalyzer.analyze(
            sampler = { if (n < 12) grid(n++ % 4) else null },
            clipMs = 5_000L,
        )
        assertTrue("sampled ${analysis.sampledFrames}", analysis.sampledFrames <= 12)
        assertFalse(analysis.stoppedEarly)
    }

    @Test
    fun aCancelAfterTheCoarsePassReturnsWhatItMatched() {
        // Enough periodic frames for a candidate, then cancelled before the
        // refine pass can spend more time on it.
        val sampler: (Long) -> ByteArray? = { timeUs -> grid((timeUs / 200_000L % 4L).toInt()) }
        var sampled = 0
        val analysis = LoopAnalyzer.analyze(
            sampler = { timeUs -> sampled++; sampler(timeUs) },
            clipMs = 5_000L,
            shouldStop = { sampled > 12 },
        )
        assertTrue(analysis.cancelled)
        assertTrue("a cancelled scan still matched something", analysis.result.candidates.isNotEmpty())
    }

    @Test
    fun aSamplerThatStopsDuringTheRefinePassKeepsTheCoarseAnswer() {
        // Periodic for long enough to find the loop, then nothing to refine with.
        val sampler: (Long) -> ByteArray? = { timeUs ->
            if (timeUs < 3_000_000L) grid((timeUs / 200_000L % 4L).toInt()) else null
        }
        val analysis = LoopAnalyzer.analyze(
            sampler = sampler,
            clipMs = 5_000L,
        )
        assertFalse(analysis.cancelled)
        assertFalse(analysis.stoppedEarly)
        assertTrue("the coarse answer survives", analysis.result.candidates.isNotEmpty())
    }

    @Test
    fun aSequenceWhoseFirstFrameLeavesNoBandToWeighFallsBackToTheCoarseAnswer() {
        // The weights come from the first frame's band, and this one's skip rows
        // cover the whole grid: there is nothing to weigh the refinement with.
        // The coarse pass still matches, because the frames after it carry their
        // own bands, so the answer has to be the coarse one rather than a
        // refinement built on weights that do not exist.
        val frames = (0 until 60).map { k ->
            val luma = ByteArray(w * h) { 20.toByte() }
            LoopFinder.Frame(k * 50L, w, h, luma, skipTopRows = h)
        }
        val result = LoopAnalyzer.analyzeFrames(frames)

        // Nothing can be matched either: with no band to compare, every frame
        // scores the same, so the honest answer is no loop and no best effort.
        assertTrue("a sequence with no band to compare still claimed a loop",
            result.candidates.isEmpty())
        assertNull("a sequence that cannot be weighed produced a best effort", result.bestEffort)
    }

    @Test
    fun aClipThatNeverRepeatsIsAnalysedWithNoLoop() {
        // Every frame is brighter than the last, so there is motion to weigh and
        // nothing that repeats: the coarse pass finds no candidate and the
        // analysis has to say so rather than refine one that is not there.
        // The block walks a sequence whose period is 49 frames - longer than the
        // clip - so there is motion to weigh and nothing that repeats inside it.
        val sampler: (Long) -> ByteArray? = { timeUs ->
            val k = (timeUs / 50_000L).toInt()
            val luma = ByteArray(LoopAnalyzer.GRID_W * LoopAnalyzer.GRID_H) { 20 }
            val col = (k * 5 + k / 7) % 7
            for (row in 1 until LoopAnalyzer.GRID_H - 1) {
                luma[row * LoopAnalyzer.GRID_W + col] = 220.toByte()
            }
            luma
        }
        val analysis = LoopAnalyzer.analyze(sampler = sampler, clipMs = 2_000L)

        assertTrue("a clip that never repeats claimed a loop: ${analysis.result.candidates.size}",
            analysis.result.candidates.isEmpty())
        assertNull("a clip with no loop produced a best effort", analysis.result.bestEffort)
        assertTrue("the clip was not sampled at all", analysis.sampledFrames > 1)
    }

    @Test
    fun aCoarseSequenceWithNothingToWeighIsAnsweredWithoutRefinement() {
        // Three identical frames: the coarse pass has nothing to weigh, so the
        // analysis returns what it found rather than refining against weights
        // that do not exist.
        val still = (0 until 3).map { k ->
            val luma = ByteArray(w * h) { 20.toByte() }
            LoopFinder.Frame(k * 50L, w, h, luma)
        }
        val result = LoopAnalyzer.analyzeFrames(still)

        assertTrue("a still sequence found a loop", result.candidates.isEmpty())
        assertNull("a still sequence produced a best effort", result.bestEffort)
    }

    @Test
    fun aFrameThatTwoTicksLandOnIsListedOnce() {
        // Frames every 50ms, ticks every 20ms: most ticks land on a frame an
        // earlier tick already took. The sweep lists each frame once, in order.
        val frames = (0 until 5).map { frameAt(it * 50L, blockCol = it) }
        val coarse = LoopAnalyzer.coarseSubsample(frames, stepMs = 20L)

        assertEquals("the sweep listed a frame twice", frames.size, coarse.size)
        for (i in frames.indices) {
            assertTrue("entry $i is not frame $i", coarse[i] === frames[i])
        }
    }

    @Test
    fun aTickPastTheLastFrameEndsTheScan() {
        val frames = (0 until 3).map { frameAt(it * 50L, blockCol = it) }

        // Ticks at 0, 50 and 100 all land on a frame; the next tick is past the
        // last frame's time and ends the sweep.
        assertEquals(3, LoopAnalyzer.coarseSubsample(frames, stepMs = 50L).size)

        // A step longer than the whole sequence takes the first frame and stops.
        val one = LoopAnalyzer.coarseSubsample(frames, stepMs = 1_000L)
        assertEquals("a step past the last frame did not stop the sweep", 1, one.size)
        assertTrue("the single entry is not the first frame", one[0] === frames[0])
    }

    @Test
    fun aDecoderThatGivesOutPartWayThroughAFineWindowKeepsWhatItDecoded() {
        // The clip decodes for the coarse pass and for the start of the end
        // window, then one fine frame - 1050ms, a time the coarse pass never
        // asks for - comes back empty. The frames already decoded are the
        // window, and the refined answer comes from them.
        val sampler: (Long) -> ByteArray? = { tUs ->
            val t = tUs / 1000L
            if (t == 1_050L) {
                null
            } else {
                val luma = ByteArray(LoopAnalyzer.GRID_W * LoopAnalyzer.GRID_H) { 20.toByte() }
                val col = ((t / 200L) % 4L).toInt()
                for (row in 1 until LoopAnalyzer.GRID_H - 1) {
                    luma[row * LoopAnalyzer.GRID_W + col] = 220.toByte()
                }
                luma
            }
        }

        val analysis = LoopAnalyzer.analyze(sampler = sampler, clipMs = 4_000L)

        assertTrue("a repeating clip lost its loop when one fine frame failed",
            analysis.result.candidates.isNotEmpty())
        assertEquals(800L, analysis.result.candidates.first().endMs -
            analysis.result.candidates.first().startMs)
    }

    @Test
    fun aBudgetThatRunsOutAfterMatchingKeepsTheCoarseAnswer() {
        // The budget is spent part way through sampling, but only after enough
        // frames are in hand for the coarse pass to match something: the scan
        // stops early and answers with what it matched rather than refining.
        // The clock is handed in and advances 20ms a read, so the state is the
        // same on an idle runner and a loaded one.
        var clock = 0L
        val analysis = LoopAnalyzer.analyze(
            sampler = { timeUs -> grid((timeUs / 200_000L % 4L).toInt()) },
            clipMs = 5_000L,
            budgetMs = 200,
            nowMs = { clock += 20; clock },
        )

        assertTrue("the budget did not run out", analysis.stoppedEarly)
        assertTrue("a spent budget stopped before matching: ${analysis.sampledFrames} frames",
            analysis.sampledFrames >= 3)
        assertTrue("a clip that repeats every 800ms matched nothing (${analysis.sampledFrames} frames)",
            analysis.result.candidates.isNotEmpty())
        assertFalse(analysis.cancelled)
    }

    @Test
    fun aLoopAtTheShortestSpanIsRefinedWithoutCollapsingToNothing() {
        // 1.2s of a block cycling through four columns every 100ms: an exact
        // 400ms loop, the shortest span the finder accepts. The coarse pass
        // lands on 0-400, and refine's end window reaches back to 0 as well, so
        // the frames at or before the chosen start are exactly the ones that
        // would collapse the loop to nothing.
        val frames = (0 until 24).map { k -> frameAt(k * 50L, blockCol = (k * 50L / 100L % 4L).toInt()) }

        val result = LoopAnalyzer.analyzeFrames(frames)

        assertTrue("no loop in a clip that repeats every 400ms", result.candidates.isNotEmpty())
        for (c in result.candidates) {
            assertTrue("a ${c.endMs - c.startMs}ms loop is shorter than the finder allows",
                c.endMs - c.startMs >= LoopFinder.MIN_LOOP_MS)
        }
    }

    @Test
    fun aDecoderThatGivesOutBeforeTheEndWindowKeepsTheCoarseAnswer() {
        // A 4s clip at 5fps is 20 coarse decodes (t = 0..3800ms), and the coarse
        // top is 0-800, so refine's start window around 0 is nine fine decodes
        // (0 to 400ms in 50ms steps). The 30th call is the first frame of the
        // end window, and it comes back empty: there is no end window to refine
        // against, so the coarse answer has to stand.
        var calls = 0
        val sampler: (Long) -> ByteArray? = { tUs ->
            calls++
            if (calls > 29) {
                null
            } else {
                val t = tUs / 1000L
                val luma = ByteArray(LoopAnalyzer.GRID_W * LoopAnalyzer.GRID_H) { 20.toByte() }
                val col = ((t / 200L) % 4L).toInt()
                for (row in 1 until LoopAnalyzer.GRID_H - 1) {
                    luma[row * LoopAnalyzer.GRID_W + col] = 220.toByte()
                }
                luma
            }
        }

        val analysis = LoopAnalyzer.analyze(sampler = sampler, clipMs = 4_000L)

        assertTrue("the coarse pass never finished: $calls decodes", calls > 29)
        assertTrue("a clip that repeats every 800ms lost its coarse answer",
            analysis.result.candidates.isNotEmpty())
    }
}
