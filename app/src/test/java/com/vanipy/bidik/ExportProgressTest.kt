package com.vanipy.bidik

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ExportProgressTest {

    private var now = 0L
    private fun progress() = ExportProgress("Re-encoding MP4") { now }

    @Test
    fun beforeAnyFrameItSaysWhatItIsDoing() {
        val p = progress()
        now = 1500
        val s = p.snapshot()
        assertEquals(-1, s.percent)
        assertEquals("opening the recording", s.stage)
        assertEquals("", s.frames)
        assertEquals("2 s elapsed", s.elapsed)
    }

    @Test
    fun reportsPassFramesPercentSpeedAndEta() {
        val p = progress()
        p.plan(listOf("re-encoding video frames", "copying the sound", "writing the file"))
        p.advance()
        for (f in 1..60) {
            now = f * 500L // 2 frames/s
            p.frames(f.toLong(), 228)
        }
        val s = p.snapshot()
        assertEquals("pass 1 of 3: re-encoding video frames", s.stage)
        assertEquals("frame 60 of 228", s.frames)
        assertEquals(26, s.percent)
        assertEquals("2.0 frames/s", s.speed)
        // 168 frames left at 2/s = 84 s
        assertEquals("about 1 min 24 s left", s.eta)
        assertEquals("30 s elapsed", s.elapsed)
    }

    @Test
    fun speedFollowsTheRecentWindowNotTheWholeRun() {
        val p = progress()
        p.plan(listOf("a"))
        p.advance()
        // 100 fast frames in the first 10 s, then slow: 1 frame/s.
        for (f in 1..100) { now = f * 100L; p.frames(f.toLong(), 400) }
        for (f in 1..20) { now = 10_000L + f * 1000L; p.frames(100L + f, 400) }
        val s = p.snapshot()
        assertEquals("1.0 frames/s", s.speed)
        assertEquals("about 4 min 40 s left", s.eta)
    }

    @Test
    fun aStallPullsTheEstimateDown() {
        val p = progress()
        p.plan(listOf("a"))
        p.advance()
        for (f in 1..10) { now = f * 1000L; p.frames(f.toLong(), 100) }
        val before = p.snapshot().speed
        now += 20_000L // nothing for 20 s
        val after = p.snapshot().speed
        assertEquals("1.0 frames/s", before)
        assertTrue("stall must lower speed: $after", after.removeSuffix(" frames/s").toDouble() < 0.5)
    }

    @Test
    fun nextPassResetsTheCounters() {
        val p = progress()
        p.plan(listOf("video", "sound", "file"))
        p.advance()
        now = 1000; p.frames(5, 5)
        assertEquals("finishing this pass", p.snapshot().eta)
        p.advance()
        val s = p.snapshot()
        assertEquals("pass 2 of 3: sound", s.stage)
        assertEquals("", s.frames)
    }

    @Test
    fun durationFormat() {
        assertEquals("7 s", ExportProgress.duration(7000))
        assertEquals("1 min 05 s", ExportProgress.duration(65_000))
    }

    @Test
    fun aProgressWithNoClockOfItsOwnStillReportsElapsedTime() {
        val p = ExportProgress("Exporting")
        val s = p.snapshot()
        assertEquals("Exporting", s.title)
        assertTrue("elapsed ${s.elapsed}", s.elapsed.endsWith("elapsed"))
    }

    @Test
    fun advancingWithNoPlanKeepsTheOpeningStage() {
        val p = progress()
        p.advance()
        val s = p.snapshot()
        assertEquals("opening the recording", s.stage)
        assertEquals(-1, s.percent)
    }

    @Test
    fun advancingPastTheLastPlannedStageKeepsItsName() {
        val p = progress()
        p.plan(listOf("writing the file"))
        p.advance()
        p.advance()
        val s = p.snapshot()
        assertTrue("stage ${s.stage}", s.stage.contains("writing the file"))
    }

    @Test
    fun framesThatGoBackwardsLeaveTheEtaUnestimated() {
        val p = progress()
        p.plan(listOf("a"))
        p.advance()
        now = 1000
        p.frames(50, 400)
        now = 2000
        p.frames(50, 400)
        now = 3000
        p.frames(10, 400)
        val s = p.snapshot()
        assertEquals("estimating time left...", s.eta)
    }

    @Test
    fun thePlainTextLeavesOutLinesThatHaveNothingToSay() {
        val p = progress()
        val before = p.snapshot().text()
        assertEquals("Re-encoding MP4: opening the recording\n0 s elapsed", before)
        p.plan(listOf("writing the file"))
        p.advance()
        now = 2000
        p.frames(10, 100)
        val during = p.snapshot().text()
        assertTrue("during ${during.replace("\n", " | ")}", during.contains("frame 10 of 100"))
        assertTrue(during.contains("frames/s") || during.contains("measuring speed"))
    }

    @Test
    fun framesThatDoNotMoveLeaveTheEtaUnestimated() {
        val p = progress()
        p.plan(listOf("a"))
        p.advance()
        now = 1000
        p.frames(20, 400)
        now = 2000
        p.frames(20, 400)
        assertEquals("estimating time left...", p.snapshot().eta)
    }

    @Test
    fun aPassThatNeverMovesSaysItIsStillMeasuring() {
        val p = progress()
        p.plan(listOf("re-encoding video frames"))
        p.advance()
        now = 1_000
        p.frames(10, 100)
        // The same frame at the same instant: the window has no width yet, so
        // there is no rate to quote and no honest estimate to give.
        p.frames(10, 100)
        val s = p.snapshot()
        assertEquals("measuring speed...", s.speed)
        assertEquals("estimating time left...", s.eta)
    }

    @Test
    fun aFrameCountThatGoesBackwardsIsNotARate() {
        val p = progress()
        p.plan(listOf("re-encoding video frames"))
        p.advance()
        now = 1_000
        p.frames(10, 100)
        now = 2_000
        p.frames(5, 100)
        val s = p.snapshot()
        assertEquals("measuring speed...", s.speed)
        assertEquals("estimating time left...", s.eta)
    }

    @Test
    fun advancingPastTheLastPlannedPassKeepsTheNameItHad() {
        val p = progress()
        p.plan(listOf("re-encoding video frames", "copying the sound"))
        p.advance()
        p.advance()
        // An exporter that reports one more pass than it planned keeps the last
        // name rather than blanking the line the user is reading.
        p.advance()
        assertEquals("pass 3 of 2: copying the sound", p.snapshot().stage)
    }
}
