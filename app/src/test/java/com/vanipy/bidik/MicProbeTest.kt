package com.vanipy.bidik

import android.media.MediaRecorder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The level test that would have caught 0.1.19's silent track: the encoder
 * was configured and fed, and the microphone was delivering nothing. These
 * pin the measurement, the silence threshold and the source choice.
 */
class MicProbeTest {

    @Test
    fun digitalSilenceMeasuresZero() {
        assertEquals(0, MicProbe.peakOf(ShortArray(1024)))
    }

    @Test
    fun thePeakIsTheLargestMagnitudeEitherSign() {
        val samples = shortArrayOf(12, -1000, 500, -300, 0)
        assertEquals(1000, MicProbe.peakOf(samples))
    }

    @Test
    fun onlyTheFilledPartOfTheBufferCounts() {
        val samples = shortArrayOf(9000, 9000, 9000, 0, 0)
        assertEquals(0, MicProbe.peakOf(samples, count = 0))
        assertEquals(9000, MicProbe.peakOf(samples, count = 3))
    }

    @Test
    fun theNoiseFloorOfADeadInputIsSilent() {
        // 0.1.19's track peaked at -53 dB: about 90 counts of a 32767 scale.
        val dead = ShortArray(4096) { if (it % 2 == 0) 90 else -90 }
        assertFalse(MicProbe.hasSignal(MicProbe.peakOf(dead)))
    }

    @Test
    fun speechIsNotSilent() {
        val speech = ShortArray(4096) { if (it % 2 == 0) 6000 else -6000 }
        assertTrue(MicProbe.hasSignal(MicProbe.peakOf(speech)))
    }

    @Test
    fun theWorkingSourceIsUsedAsItIs() {
        assertEquals(
            MediaRecorder.AudioSource.MIC,
            MicProbe.chooseSource(micPeak = 8000, camcorderPeak = -1)
        )
    }

    @Test
    fun theOtherSourceIsUsedWhenTheFirstDeliversNothing() {
        assertEquals(
            MediaRecorder.AudioSource.CAMCORDER,
            MicProbe.chooseSource(micPeak = 40, camcorderPeak = 7000)
        )
    }

    @Test
    fun theVerdictIsPlain() {
        assertEquals("hearing you", MicProbe.verdictFor(9000))
        assertEquals("hearing nothing", MicProbe.verdictFor(0))
        assertEquals("hearing nothing", MicProbe.verdictFor(199))
        assertEquals("hearing you", MicProbe.verdictFor(200))
    }

    @Test
    fun theMeterStaysInsideItsBar() {
        assertEquals(0, MicProbe.meterPercent(0))
        assertEquals(100, MicProbe.meterPercent(32767))
        for (peak in listOf(1, 90, 500, 3000, 20000)) {
            val percent = MicProbe.meterPercent(peak)
            assertTrue("peak=$peak gave $percent", percent in 0..100)
        }
    }

    @Test
    fun aLouderSignalFillsMoreOfTheMeter() {
        val quiet = MicProbe.meterPercent(300)
        val speech = MicProbe.meterPercent(6000)
        assertTrue("quiet=$quiet speech=$speech", speech > quiet)
    }

    @Test
    fun aPhoneThatFeedsNeitherStillRecordsWithTheUsualSource() {
        assertEquals(
            MediaRecorder.AudioSource.MIC,
            MicProbe.chooseSource(micPeak = 40, camcorderPeak = 40)
        )
    }
}
