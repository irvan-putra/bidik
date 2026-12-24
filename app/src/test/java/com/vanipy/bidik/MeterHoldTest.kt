package com.vanipy.bidik

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * When a meter reading takes over the held peak.
 *
 * The hold is what lets a loud moment stay on the bar after the sound has gone.
 * Its expiry was the one arm in DubActivity that the device runs measured only
 * sometimes, because reaching it depended on the meter running for more than
 * [LevelMeter.PEAK_HOLD_MS] without a louder reading. Asking the question
 * directly removes the clock from the test without changing what the app does.
 */
class MeterHoldTest {

    @Test
    fun aLouderReadingTakesTheHold() {
        assertTrue(DubActivity.takesHold(peak = 9_000, held = 0, sinceHeldMs = 0))
        assertTrue(DubActivity.takesHold(peak = 9_000, held = 9_000, sinceHeldMs = 0))
    }

    @Test
    fun aQuieterReadingInsideTheHoldLeavesItAlone() {
        assertFalse(DubActivity.takesHold(peak = 200, held = 9_000, sinceHeldMs = 0))
        assertFalse(
            DubActivity.takesHold(
                peak = 200, held = 9_000, sinceHeldMs = LevelMeter.PEAK_HOLD_MS
            )
        )
    }

    @Test
    fun aQuieterReadingAfterTheHoldExpiresTakesOver() {
        assertTrue(
            DubActivity.takesHold(
                peak = 200, held = 9_000, sinceHeldMs = LevelMeter.PEAK_HOLD_MS + 1
            )
        )
    }
}
