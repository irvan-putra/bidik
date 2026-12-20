package com.vanipy.bidik

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * MotionTrace: the smoothed summary the motion dot draws, fed by the same
 * accelerometer samples that go into the CSV. Plain JVM tests - no Android
 * class is involved - so the smoothing is checked here rather than through
 * a recording.
 */
class MotionTraceTest {

    private fun feed(trace: MotionTrace, n: Int, x: Float, y: Float, z: Float) {
        repeat(n) { trace.onSample(x, y, z) }
    }

    @Test
    fun aPhoneSittingStillShowsNoTiltAndNoEnergy() {
        val trace = MotionTrace()
        feed(trace, 50, 0f, 0f, 9.81f)

        assertEquals(0f, trace.tiltX, 0.0001f)
        assertEquals(0f, trace.tiltY, 0.0001f)
        assertEquals(0f, trace.energy, 0.0001f)
    }

    @Test
    fun theFirstSampleMovesTheDotAFifthOfTheWay() {
        val trace = MotionTrace()
        trace.onSample(10f, -5f, 9.81f)

        assertEquals(2f, trace.tiltX, 0.0001f)
        assertEquals(-1f, trace.tiltY, 0.0001f)
    }

    @Test
    fun aHeldTiltSettlesOnTheTiltItself() {
        val trace = MotionTrace()
        feed(trace, 60, 10f, -4f, 9.81f)

        assertEquals(10f, trace.tiltX, 0.01f)
        assertEquals(-4f, trace.tiltY, 0.01f)
    }

    @Test
    fun aJoltRaisesEnergyAndStillnessLetsItDecay() {
        val trace = MotionTrace()
        feed(trace, 20, 10f, 0f, 9.81f)
        val jolted = trace.energy
        assertTrue("a jolt raised no energy: $jolted", jolted > 0.1f)

        feed(trace, 20, 0f, 0f, 9.81f)
        assertTrue(
            "energy did not decay after the phone settled: ${trace.energy}",
            trace.energy < jolted / 4f
        )
    }

    @Test
    fun gravityAloneIsNotMovement() {
        // Magnitude at rest is 9.81, so the subtraction has to leave nothing:
        // a phone lying on a table must not read as being handled.
        val trace = MotionTrace()
        feed(trace, 100, 0f, 0f, 9.81f)
        assertEquals(0f, trace.energy, 0.0001f)

        val upsideDown = MotionTrace()
        feed(upsideDown, 100, 0f, 0f, -9.81f)
        assertEquals(0f, upsideDown.energy, 0.0001f)
    }
}
