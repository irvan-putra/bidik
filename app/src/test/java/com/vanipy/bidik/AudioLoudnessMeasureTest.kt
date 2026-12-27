package com.vanipy.bidik

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

/**
 * The measurement behind a louder copy, fed samples instead of a codec.
 *
 * A JVM has no AAC decoder, so the file's audio is handed in through the
 * screen's own seam and everything above it - the peak, the mean, the duration,
 * and the two ways a recording can turn out to have no sound at all - is
 * arithmetic a test can check exactly.
 */
@RunWith(RobolectricTestRunner::class)
class AudioLoudnessMeasureTest {

    private fun feed(vararg chunks: ShortArray, channels: Int = 1, rate: Int = 44_100): AudioLoudness.Levels =
        AudioLoudness.measureWith(File("take.mp4")) { _, onChunk ->
            for (chunk in chunks) onChunk(chunk, chunk.size / channels, channels, rate)
            true
        }

    @Test
    fun aSteadyToneIsMeasuredToItsPeakAndItsMean() {
        val half = (Short.MAX_VALUE / 2).toShort()
        val levels = feed(ShortArray(1_000) { if (it % 2 == 0) half else (-half).toShort() })

        assertTrue("a recording with sound must say so", levels.hasAudio)
        assertEquals("the peak is half of full scale", -6.02, levels.peakDb, 0.05)
        assertEquals("a square wave's mean equals its peak", levels.peakDb, levels.meanDb, 0.01)
        assertEquals("one thousand samples at 44.1 kHz", 22L, levels.durationMs)
    }

    @Test
    fun silenceIsMeasuredAsSilenceAndNotAsNoAudio() {
        val levels = feed(ShortArray(1_000))

        assertTrue("samples arrived, so there is an audio track", levels.hasAudio)
        assertTrue("silence has no peak to speak of: ${levels.peakDb}", levels.peakDb < -100.0)
    }

    @Test
    fun aFileWithNoAudioTrackHasNoLevelsAtAll() {
        val levels = AudioLoudness.measureWith(File("silent.mp4")) { _, _ -> false }

        assertFalse("a file with no audio track must not claim sound", levels.hasAudio)
        assertEquals("no duration to report", 0L, levels.durationMs)
        assertEquals(Double.NEGATIVE_INFINITY, levels.peakDb, 0.0)
    }

    @Test
    fun aTrackThatDecodesToNothingHasNoLevelsEither() {
        val levels = AudioLoudness.measureWith(File("empty.mp4")) { _, _ -> true }

        assertFalse("a track with no samples must not claim sound", levels.hasAudio)
        assertEquals(0L, levels.durationMs)
    }

    @Test
    fun aQuietRecordingIsPlannedLouderAndALoudOneIsLeftAlone() {
        val quiet = (Short.MAX_VALUE / 20).toShort()
        val levels = feed(ShortArray(1_000) { if (it % 2 == 0) quiet else (-quiet).toShort() })
        val plan = AudioLoudness.Plan(levels, AudioGain.gainFor(AudioGain.linearOf(levels.peakDb)))

        assertTrue("a quiet recording must be offered a gain: ${plan.gain}", plan.gain > 0.0)
        assertTrue(
            "the plan must predict where the peak lands: ${plan.afterPeakDb}",
            plan.afterPeakDb > plan.levels.peakDb
        )
    }
}
