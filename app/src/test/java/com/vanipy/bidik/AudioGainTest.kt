package com.vanipy.bidik

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.sin

/**
 * The louder-copy arithmetic: one gain from the track's own peak, never
 * quieter, capped so hiss cannot be blown up, and no clipping by
 * construction.
 *
 * These are the numbers that decide whether his quiet take comes out
 * audible or distorted, so they are checked directly rather than judged
 * by ear later.
 */
class AudioGainTest {

    @Test
    fun aVeryQuietTrackStopsAtTheBoostCap() {
        // -28 dB peak would need +27 dB; the cap keeps it at +24.
        val gain = AudioGain.gainFor(AudioGain.linearOf(-28.0))
        assertEquals(AudioGain.MAX_BOOST_DB, AudioGain.dbOf(gain), 0.01)
    }

    @Test
    fun aModeratelyQuietTrackLandsJustUnderFullScale() {
        // -13 dB peak needs +12 dB to reach the -1 dB target.
        val gain = AudioGain.gainFor(AudioGain.linearOf(-13.0))
        assertEquals(12.0, AudioGain.dbOf(gain), 0.01)
        assertEquals(
            AudioGain.TARGET_PEAK_DB,
            AudioGain.dbOf(AudioGain.peakAfter(AudioGain.linearOf(-13.0), gain)),
            0.01
        )
    }

    @Test
    fun aLoudTrackIsLeftAlone() {
        assertEquals(1.0, AudioGain.gainFor(AudioGain.linearOf(-1.0)), 0.0001)
        assertEquals(1.0, AudioGain.gainFor(AudioGain.linearOf(0.0)), 0.0001)
        assertEquals("never make a track quieter", 1.0, AudioGain.gainFor(0.9), 0.0001)
    }

    @Test
    fun silenceIsLeftAlone() {
        assertEquals(1.0, AudioGain.gainFor(0.0), 0.0001)
        assertEquals(Double.NEGATIVE_INFINITY, AudioGain.dbOf(0.0), 0.0)
    }

    @Test
    fun theBoostNeverClipsTheWaveform() {
        // A 1 kHz-ish tone whose loudest sample sits at -13 dB.
        val peak = AudioGain.linearOf(-13.0) * Short.MAX_VALUE
        val pcm = ShortArray(2_048) {
            (peak * sin(2.0 * Math.PI * it / 64.0)).toInt().toShort()
        }
        val gain = AudioGain.gainFor(PcmLevels.peak(pcm))
        val clamped = AudioGain.apply(pcm, pcm.size, gain)
        assertEquals("a gain from the measured peak must never clip", 0, clamped)
        val loudest = pcm.maxOf { abs(it.toInt()) }
        assertTrue("still inside the sample range", loudest < Short.MAX_VALUE)
        assertTrue(
            "peaks land near -1 dB of full scale",
            loudest > AudioGain.linearOf(-1.5) * Short.MAX_VALUE
        )
    }

    @Test
    fun aRunawayGainIsClampedRatherThanTorn() {
        val pcm = shortArrayOf(30_000, -30_000, 1_000, -1_000)
        val clamped = AudioGain.apply(pcm, pcm.size, 8.0)
        assertEquals(2, clamped)
        assertEquals(Short.MAX_VALUE.toInt(), pcm[0].toInt())
        assertEquals(Short.MIN_VALUE.toInt(), pcm[1].toInt())
        assertEquals(8_000, pcm[2].toInt())
    }

    @Test
    fun aPeakThatIsNotANumberIsLeftAlone() {
        // A measurement that divided by nothing can come back NaN. The
        // guard has to catch it, because NaN fails every comparison and
        // would otherwise sail through to a gain of NaN.
        assertEquals(1.0, AudioGain.gainFor(Double.NaN), 1e-9)
    }

    @Test
    fun anEmptyBufferHasNoLevel() {
        assertEquals(0.0, PcmLevels.rms(ShortArray(0)), 1e-9)
        assertEquals(0.0, PcmLevels.rms(ShortArray(8), count = 0), 1e-9)
        assertEquals(
            Double.NEGATIVE_INFINITY,
            PcmLevels.rmsDb(ShortArray(0)),
            1e-9
        )
    }

    @Test
    fun theRmsLevelOfAKnownBufferIsWhatItSays() {
        // A constant buffer has an RMS equal to its own amplitude.
        val half = ShortArray(16) { (Short.MAX_VALUE / 2).toShort() }
        val expected = (Short.MAX_VALUE / 2).toDouble() / Short.MAX_VALUE
        assertEquals(expected, PcmLevels.rms(half), 1e-6)
        assertEquals(AudioGain.dbOf(expected), PcmLevels.rmsDb(half), 1e-6)
    }

    @Test
    fun theLevelsOfAKnownBufferAreWhatTheySay() {
        val full = ShortArray(100) { if (it % 2 == 0) Short.MAX_VALUE else Short.MIN_VALUE }
        assertEquals(1.0, PcmLevels.peak(full), 0.0001)
        assertEquals(1.0, PcmLevels.rms(full), 0.0001)
        assertEquals(0.0, PcmLevels.peak(ShortArray(50)), 0.0001)
        assertEquals(
            Double.NEGATIVE_INFINITY,
            PcmLevels.peakDb(ShortArray(10)),
            0.0
        )
    }

    @Test
    fun theWordsMatchTheChange() {
        assertEquals(
            "the sound was made much louder",
            AudioGain.describe(-28.0, -4.0)
        )
        assertEquals("the sound was made clearly louder", AudioGain.describe(-13.0, -1.0))
        assertEquals("the sound was made a little louder", AudioGain.describe(-6.0, -2.0))
        assertEquals(
            "the sound was already loud enough, so it was left alone",
            AudioGain.describe(-2.0, -2.0)
        )
        assertEquals(
            "the track was silent, so it was left alone",
            AudioGain.describe(Double.NEGATIVE_INFINITY, Double.NEGATIVE_INFINITY)
        )
    }
}
