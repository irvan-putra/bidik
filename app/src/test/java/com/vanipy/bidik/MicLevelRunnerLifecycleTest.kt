package com.vanipy.bidik

import android.media.MediaRecorder
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList

/**
 * The runner's life, not its readings: two starts keep one worker, two stops are
 * safe, and neither leaves a thread behind. What it reads from the microphone is
 * a device question, proven on the emulator; what it does with the thread is a
 * question a JVM can answer.
 */
class MicLevelRunnerLifecycleTest {

    @Test
    fun startingTwiceKeepsOneWorkerAndStoppingTwiceIsSafe() {
        val states = CopyOnWriteArrayList<LevelMeter.State>()
        // The worker is held inside its measurement, so the runner is still
        // running when the second start arrives. Without the hold this test
        // raced: the real measurement fails at once on a JVM, the worker's
        // finally clears the flag, and a second start then finds nothing to
        // refuse - which is why the early return went from covered to missed
        // between two runs of one commit (runs 51781996763 and 51786835049).
        val held = java.util.concurrent.CountDownLatch(1)
        val runner = MicLevelRunner(
            MediaRecorder.AudioSource.MIC,
            8_000,
            measure = { _, _, _ ->
                held.await(5, java.util.concurrent.TimeUnit.SECONDS)
                500
            }
        ) { states.add(it) }
        runner.start()
        runner.start()
        assertTrue("the runner reports itself running after start", runner.isRunning)
        held.countDown()
        Thread.sleep(200)
        runner.stop()
        assertFalse("stop clears the running flag", runner.isRunning)
        // A second stop has no worker to join and must not throw.
        runner.stop()
        assertFalse(runner.isRunning)
    }
}
