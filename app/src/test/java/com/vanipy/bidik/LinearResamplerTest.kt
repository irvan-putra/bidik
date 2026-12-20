package com.vanipy.bidik

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * LinearResampler: the mono mixdown and sample-rate conversion the sound
 * cleaner uses before it measures loudness. Pure JVM tests - the class takes
 * plain short arrays - so the interpolation is checked exactly here instead
 * of through a decoded file.
 */
class LinearResamplerTest {

    private fun pcm(vararg values: Int): ShortArray =
        ShortArray(values.size) { values[it].toShort() }

    @Test
    fun matchingRatesPassEverySampleThrough() {
        val out = mutableListOf<Float>()
        LinearResampler(48_000).feed(pcm(0, 16_384, -16_384), 3, 1, out)

        assertEquals(3, out.size)
        assertEquals(0f, out[0], 0.0001f)
        assertEquals(0.5f, out[1], 0.001f)
        assertEquals(-0.5f, out[2], 0.001f)
    }

    @Test
    fun stereoIsMixedDownToMono() {
        val out = mutableListOf<Float>()
        // frame 0: both channels full scale; frame 1: silence
        LinearResampler(48_000).feed(pcm(32_767, 32_767, 0, 0), 2, 2, out)

        assertEquals(2, out.size)
        assertEquals(1f, out[0], 0.001f)
        assertEquals(0f, out[1], 0.0001f)
    }

    @Test
    fun halvingTheRateHalvesTheSamples() {
        val out = mutableListOf<Float>()
        val resampler = LinearResampler(24_000)
        resampler.setInputRate(48_000)
        resampler.feed(pcm(0, 1000, 2000, 3000, 4000, 5000, 6000, 7000), 8, 1, out)

        assertEquals(4, out.size)
        // every other input sample, in order
        assertEquals(0f, out[0], 0.001f)
        assertEquals(2000f / 32_767f, out[1], 0.001f)
        assertEquals(4000f / 32_767f, out[2], 0.001f)
        assertEquals(6000f / 32_767f, out[3], 0.001f)
    }

    @Test
    fun doublingTheRateInterpolatesBetweenSamples() {
        val out = mutableListOf<Float>()
        val resampler = LinearResampler(48_000)
        resampler.setInputRate(24_000)
        resampler.feed(pcm(0, 3277, 6553, 9830), 4, 1, out)

        assertEquals(6, out.size)
        assertEquals(0f, out[0], 0.001f)
        // halfway between the first two samples
        assertEquals(3277f / 32_767f / 2f, out[1], 0.001f)
        assertEquals(3277f / 32_767f, out[2], 0.001f)
    }

    @Test
    fun aRateChangeStartsFromAFreshBuffer() {
        val out = mutableListOf<Float>()
        val resampler = LinearResampler(24_000)
        resampler.setInputRate(48_000)
        resampler.feed(pcm(0, 1000, 2000, 3000), 4, 1, out)
        val before = out.size

        // A new input rate throws away what was pending: the next output
        // starts at the first sample of the new buffer, not a stale tail.
        resampler.setInputRate(24_000)
        resampler.feed(pcm(16_384, 16_384), 2, 1, out)

        assertEquals(before + 2, out.size)
        assertEquals(0.5f, out[before], 0.001f)
    }

    @Test
    fun aRateThatMakesNoSenseIsIgnored() {
        val out = mutableListOf<Float>()
        val resampler = LinearResampler(48_000)
        resampler.setInputRate(0)
        resampler.setInputRate(-48_000)
        resampler.feed(pcm(16_384), 1, 1, out)

        // Still a straight pass-through at the output rate.
        assertEquals(1, out.size)
        assertEquals(0.5f, out[0], 0.001f)
    }

    @Test
    fun settingTheRateItAlreadyHasChangesNothing() {
        val out = mutableListOf<Float>()
        val resampler = LinearResampler(48_000)
        // The same rate as both the output and the current input: no reset,
        // no dropped buffer, straight pass-through.
        resampler.setInputRate(48_000)
        resampler.feed(pcm(0, 16_384), 2, 1, out)

        assertEquals(2, out.size)
        assertEquals(0.5f, out[1], 0.001f)
    }

    @Test
    fun noFramesAddsNoOutput() {
        val out = mutableListOf<Float>()
        val resampler = LinearResampler(48_000)
        resampler.feed(pcm(100, 200), 0, 1, out)
        assertTrue("empty feed produced output: $out", out.isEmpty())
    }
}
