package com.vanipy.bidik

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The words the meter puts under the bar, including the two sentences that only
 * appear when the room was quiet and the voice was not: too quiet to use, and
 * too loud. Both are read by someone standing in front of the phone, so they
 * are worth a test of their own rather than a render.
 */
class LevelMeterWordsTest {

    @Test
    fun beforeThereIsAReadingThereAreNoWords() {
        assertEquals("", LevelMeter.labelFor(LevelMeter.Reading.CHECKING))
    }

    @Test
    fun aVoiceTheMeterCanHearButBarelyUseSaysSo() {
        // room peak 1 is below SILENT_PEAK, so it is not counted as the room;
        // peak 100 is about -50 dBFS, which is above the room and still too quiet.
        assertEquals(
            "the microphone hears you, but too quietly to use",
            LevelMeter.summary(roomPeak = 1, speechPeak = 100)
        )
    }

    @Test
    fun aVoiceThatIsClippingSaysTooLoudly() {
        // peak 20000 is about -4 dBFS, above the -6 dB good band.
        assertEquals(
            "the microphone hears you, and too loudly",
            LevelMeter.summary(roomPeak = 1, speechPeak = 20_000)
        )
    }
}
