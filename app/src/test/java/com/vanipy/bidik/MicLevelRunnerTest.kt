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
        val runner = MicLevelRunner(MediaRecorder.AudioSource.MIC, 16_000) { _ -> }
        runner.start()
        Thread.sleep(200)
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
}
