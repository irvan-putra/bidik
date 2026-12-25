package com.vanipy.bidik

import android.media.MediaRecorder
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The meter's runner says what it is doing.
 *
 * It reads the microphone on its own thread until something stops it. A runner
 * whose thread has gone but which still reports itself running is worse than no
 * meter: the screen believes it has a live microphone, and the next stop() joins
 * a thread that finished long ago.
 */
class MicLevelRunnerTest {

    /**
     * The default measurement is the real one.
     *
     * The seam defaults to MicProbe.measure, and that default had never run in
     * a JVM: the ratchet caught it, MicLevelRunner's function coverage falling
     * 100% to 87.5% on the commit that added the seam. A JVM has no microphone,
     * so the call is expected to fail or return nothing, but the real call is
     * what must run, and the runner must still end honestly.
     */
    @Test
    fun theDefaultMeasurementIsTheRealOne() {
        // The real measurement either publishes a level or fails and ends the
        // thread. Both are proof it was called, so this waits for whichever
        // happens instead of sleeping 200 ms and hoping the call had landed.
        val published = java.util.concurrent.CountDownLatch(1)
        val runner = MicLevelRunner(MediaRecorder.AudioSource.MIC, 16_000) { _ -> published.countDown() }
        runner.start()
        val deadline = System.currentTimeMillis() + 10_000
        while (runner.isRunning && published.count > 0L && System.currentTimeMillis() < deadline) {
            Thread.sleep(10)
        }
        runner.stop()

        assertFalse(
            "the runner must end honestly even when the real measurement fails",
            runner.isRunning
        )
    }

    @Test
    fun aRunnerWhoseLoopIsInterruptedStopsReportingItselfAsRunning() {
        var readings = 0
        val runner = MicLevelRunner(
            MediaRecorder.AudioSource.MIC,
            16_000,
            measure = { _, _, _ -> 500 }
        ) { _ ->
            readings++
            // The worker interrupts itself mid-sleep: the state a teardown
            // reaches, without touching the thread running the test.
            Thread.currentThread().interrupt()
        }

        runner.start()
        // Waits for the runner's thread to end itself; the deadline is only a
        // bound on how long this will wait, never what it asserts.
        val deadline = System.currentTimeMillis() + 10_000
        while (runner.isRunning && System.currentTimeMillis() < deadline) Thread.sleep(20)

        assertTrue("the runner must have taken a reading first", readings > 0)
        assertFalse(
            "a runner whose thread has gone must not report itself running",
            runner.isRunning
        )
        // And stopping it afterwards is safe rather than a join on nothing.
        runner.stop()
        assertFalse(runner.isRunning)
    }

    /**
     * The peak marker lets go once its hold window has passed.
     *
     * The runner keeps the loudest chunk on the meter for a moment so a short
     * sound is visible at all. If the hold never expired, the bar would show a
     * peak that stopped being true a minute ago, and a screen would call a
     * quiet microphone loud because it was loud once.
     */
    @Test
    fun thePeakMarkerLetsGoAfterItsHoldWindow() {
        var readings = 0
        val states = java.util.Collections.synchronizedList(mutableListOf<LevelMeter.State>())
        val runner = MicLevelRunner(
            MediaRecorder.AudioSource.MIC,
            16_000,
            // One loud chunk, then nothing but the quiet room.
            measure = { _, _, _ ->
                readings++
                if (readings == 1) 900 else 100
            }
        ) { s -> states += s }

        runner.start()
        val deadline = System.currentTimeMillis() + LevelMeter.PEAK_HOLD_MS + 4_000
        var released = false
        while (System.currentTimeMillis() < deadline && !released) {
            Thread.sleep(20)
            synchronized(states) {
                released = states.any {
                    it.peak == 100 && it.peakPercent == LevelMeter.percentFor(100)
                }
            }
        }
        runner.stop()

        assertTrue(
            "the marker must fall to the quiet chunk once the hold window has passed",
            released
        )
    }
}
