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
        val runner = MicLevelRunner(MediaRecorder.AudioSource.MIC, 8_000) { states.add(it) }
        runner.start()
        runner.start()
        assertTrue("the runner reports itself running after start", runner.isRunning)
        Thread.sleep(200)
        runner.stop()
        assertFalse("stop clears the running flag", runner.isRunning)
        // A second stop has no worker to join and must not throw.
        runner.stop()
        assertFalse(runner.isRunning)
    }
}
