package com.vanipy.bidik

import org.junit.Assert.assertEquals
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
}
