package com.vanipy.bidik

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The timeline arithmetic the dub recorder leans on, called the way the app calls
 * it.
 *
 * bytesPerMs and needsResync were dark because every caller takes their default
 * arguments, and a default argument is its own function: a test that always
 * passes both numbers measures the body and leaves the bridge the app actually
 * uses untouched. These call them both ways.
 */
class DubTimelineMathTest {

    @Test
    fun bytesPerMillisecondWithTheDefaultsTheAppUses() {
        // 16000 samples a second, one channel, two bytes a sample: 32 bytes a
        // millisecond. Read from the constant rather than written in, so a change
        // to the rate shows up here as the arithmetic it is.
        assertEquals(
            DubTimeline.SAMPLE_RATE * DubTimeline.CHANNELS * DubTimeline.BYTES_PER_SAMPLE / 1000.0,
            DubTimeline.bytesPerMs(), 1e-9
        )
        assertEquals(32.0, DubTimeline.bytesPerMs(), 1e-9)
    }

    @Test
    fun bytesPerMillisecondWithAnotherRateAndTwoChannels() {
        assertEquals(192.0, DubTimeline.bytesPerMs(sampleRate = 48_000, channels = 2), 1e-9)
    }

    @Test
    fun driftIsHowFarApartTheTwoClocksAreWhicheverIsAhead() {
        assertEquals(400L, DubTimeline.driftMs(recordedMs = 1_000, playerMs = 1_400))
        assertEquals(400L, DubTimeline.driftMs(recordedMs = 1_400, playerMs = 1_000))
        assertEquals(0L, DubTimeline.driftMs(recordedMs = 900, playerMs = 900))
    }

    @Test
    fun resyncOnlyWhenTheDriftIsPastTheTolerance() {
        // Ordinary read jitter stays put: snapping to it would stutter the audio.
        assertFalse(DubTimeline.needsResync(recordedMs = 1_000, playerMs = 1_100))
        assertFalse(DubTimeline.needsResync(recordedMs = 1_000, playerMs = 1_150))
        assertTrue(DubTimeline.needsResync(recordedMs = 1_000, playerMs = 1_151))
        // A caller with a looser idea of drift can pass its own tolerance.
        assertFalse(DubTimeline.needsResync(1_000, 1_400, toleranceMs = 500))
    }

    @Test
    fun aClipWithNoRoomOrNoFramesTakesNothing() {
        // No picture left to fill, or no frames to write: nothing is trimmed.
        assertEquals(10, DubTimeline.framesFitting(cursorMs = 1_000, frames = 10, limitMs = 0))
        assertEquals(0, DubTimeline.framesFitting(cursorMs = 1_000, frames = 0, limitMs = 2_000))
        assertEquals(0, DubTimeline.framesFitting(cursorMs = 2_000, frames = 10, limitMs = 2_000))
    }

    @Test
    fun advancingByNothingLeavesTheCursorWhereItWas() {
        val cursor = DubCursor(DubTimeline.SAMPLE_RATE, DubTimeline.CHANNELS)
        cursor.anchor(1_000)
        val before = cursor.positionMs
        cursor.advance(0)
        assertEquals("a zero-length chunk must not move the cursor", before, cursor.positionMs)
        cursor.advance(-5)
        assertEquals(before, cursor.positionMs)
    }
}
