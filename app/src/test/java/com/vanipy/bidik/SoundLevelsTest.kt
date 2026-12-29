package com.vanipy.bidik

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The arithmetic behind the noise clean, proved without a device.
 *
 * SoundCleaner itself cannot run here: it needs a real decoder, encoder and muxer. What it keeps
 * in SoundLevels is not device code - a peak and a mean over decoded samples, the decision whether
 * a recording can be cleaned, the sentence the screen shows, and the progress figure - so it is
 * proved here, in seconds, including the cases a phone rarely reaches: a recording with no sound at
 * all, and a plan made by a copy of the app with no native remover in it.
 */
class SoundLevelsTest {

    private fun levels(peakDb: Double, meanDb: Double, hasAudio: Boolean, durationMs: Long) =
        SoundCleaner.Levels(peakDb, meanDb, hasAudio, durationMs)

    @Test
    fun aMeterNothingWasFedMeasuresNothing() {
        val meter = SoundMeter()

        // A decoder that reports a chunk with no frames in it feeds exactly this.
        meter.add(ShortArray(4), frames = 0, channels = 1)
        val measured = meter.levels(rate = 48_000, channels = 1)

        assertFalse("a recording with no samples has audio", measured.hasAudio)
        assertEquals(0L, measured.durationMs)
        assertEquals(Double.NEGATIVE_INFINITY, measured.peakDb, 0.0)
        assertEquals(Double.NEGATIVE_INFINITY, measured.meanDb, 0.0)
    }

    @Test
    fun thePeakIsTheLoudestSampleAndTheDurationIsTheSampleCount() {
        val meter = SoundMeter()
        // Half scale: -6.02 dB. 4,800 frames at 48 kHz mono is 100 ms.
        meter.add(ShortArray(4_800) { if (it == 7) 16_384 else 0 }, frames = 4_800, channels = 1)

        val measured = meter.levels(rate = 48_000, channels = 1)

        assertTrue("a chunk with a sample in it has audio", measured.hasAudio)
        assertEquals(-6.02, measured.peakDb, 0.01)
        assertEquals(100L, measured.durationMs)
    }

    @Test
    fun aQuieterChunkDoesNotLowerThePeak() {
        val meter = SoundMeter()
        meter.add(ShortArray(4_800) { 16_384 }, frames = 4_800, channels = 1)
        meter.add(ShortArray(4_800) { 1_024 }, frames = 4_800, channels = 1)

        val measured = meter.levels(rate = 48_000, channels = 1)

        assertEquals(-6.02, measured.peakDb, 0.01)
        assertEquals(200L, measured.durationMs)
    }

    @Test
    fun aCopyWithNoRemoverRefusesBeforeItMeasuresAnything() {
        // The levels are deliberately those of a healthy recording: the refusal is about the
        // build, not about the sound.
        val plan = cleanPlan(levels(-6.0, -18.0, hasAudio = true, durationMs = 1_000L),
            rnnoiseAvailable = false)

        assertFalse("a copy with no remover offered to clean", plan.usable)
        assertTrue(
            "the refusal does not say the remover is missing: '${plan.reason}'",
            plan.reason.contains("not built into this copy")
        )
        assertFalse("the refusal carried a measurement it never took", plan.levels.hasAudio)
    }

    @Test
    fun aRecordingWithNoSoundIsRefusedForThatReason() {
        val plan = cleanPlan(levels(Double.NEGATIVE_INFINITY, Double.NEGATIVE_INFINITY,
            hasAudio = false, durationMs = 0L), rnnoiseAvailable = true)

        assertFalse("a silent recording offered to clean", plan.usable)
        assertEquals("this video has no sound to clean", plan.reason)
    }

    @Test
    fun aRecordingWithSoundIsUsableAndSaysNothing() {
        val measured = levels(-6.0, -18.0, hasAudio = true, durationMs = 1_000L)

        val plan = cleanPlan(measured, rnnoiseAvailable = true)

        assertTrue("a healthy recording was refused: '${plan.reason}'", plan.usable)
        assertEquals("", plan.reason)
        assertEquals(measured, plan.levels)
    }

    @Test
    fun theSummarySaysSilentWhenThereWasNothingToHear() {
        val summary = cleanSummary(Double.NEGATIVE_INFINITY, -30.4)

        assertEquals("noise removed (silent before, -30 dB after)", summary)
    }

    @Test
    fun theSummaryNamesThePeakWhenThereWasSound() {
        val summary = cleanSummary(-12.7, -30.4)

        assertEquals("noise removed (peak -12 dB before, -30 dB after)", summary)
    }

    @Test
    fun theProgressFigureNeedsARateToDivideBy() {
        assertEquals(100L, progressMs(frames = 4_800, rate = 48_000))
        assertEquals(0L, progressMs(frames = 4_800, rate = 0))
    }
}
