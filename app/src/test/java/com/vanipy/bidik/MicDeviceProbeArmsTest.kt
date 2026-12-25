package com.vanipy.bidik

import android.media.AudioDeviceInfo
import android.media.MediaRecorder
import com.vanipy.bidik.MicDeviceProbe.Device
import com.vanipy.bidik.MicDeviceProbe.Reading
import com.vanipy.bidik.MicDeviceProbe.Speech
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The arms of the probe that read nothing and open nothing: names, fallbacks
 * and the sentences the export carries. Each one is a branch the diagnostic
 * screen can actually show, so each one is asserted with the words it shows.
 */
class MicDeviceProbeArmsTest {

    @Test
    fun anUnknownSourceIsNamedOther() {
        assertEquals("other", MicDeviceProbe.sourceName(12_345))
    }

    @Test
    fun aNameWithNothingUsableIsUnnamed() {
        assertEquals("unnamed", MicDeviceProbe.safeName(""))
        assertEquals("unnamed", MicDeviceProbe.safeName("///  "))
    }

    @Test
    fun aNameIsStrippedAndBounded() {
        assertEquals("bad name", MicDeviceProbe.safeName("bad/name!"))
        assertEquals(32, MicDeviceProbe.safeName("m".repeat(80)).length)
        assertEquals("a b", MicDeviceProbe.safeName("a   b"))
    }

    @Test
    fun bestSourceFallsBackToMicWhenNothingClearsTheBar() {
        assertEquals(MediaRecorder.AudioSource.MIC, MicDeviceProbe.bestSource(emptyList()))
        assertEquals(
            MediaRecorder.AudioSource.MIC,
            MicDeviceProbe.bestSource(listOf(Reading(MediaRecorder.AudioSource.CAMCORDER, 40, 0)))
        )
        assertEquals(
            MediaRecorder.AudioSource.CAMCORDER,
            MicDeviceProbe.bestSource(
                listOf(
                    Reading(MediaRecorder.AudioSource.MIC, 40, 0),
                    Reading(MediaRecorder.AudioSource.CAMCORDER, 400, 0)
                )
            )
        )
    }

    @Test
    fun verdictNamesWhatTheReadingsActuallySaid() {
        assertEquals("no microphone source could be opened", MicDeviceProbe.verdict(emptyList()))
        assertEquals(
            "every microphone source refused to open",
            MicDeviceProbe.verdict(listOf(Reading(1, -1, 0), Reading(2, -1, 0)))
        )
        assertEquals(
            "every microphone source read digital silence",
            MicDeviceProbe.verdict(listOf(Reading(1, 0, 0)))
        )
        assertEquals(
            "the sources carried room tone, not a voice",
            MicDeviceProbe.verdict(listOf(Reading(1, 60, 0)))
        )
        assertTrue(MicDeviceProbe.verdict(listOf(Reading(1, 900, 0))).contains("carried a voice"))
    }

    @Test
    fun speechVerdictCoversEveryBand() {
        assertEquals(
            "the microphone is digitally silent",
            MicDeviceProbe.speechVerdict(Speech(1, 0, 0, 0, 0))
        )
        assertEquals(
            "the microphone hears the room but not a voice",
            MicDeviceProbe.speechVerdict(Speech(1, 30, 100, 10, 0))
        )
        assertEquals(
            "the microphone hears a voice, only barely above the room",
            MicDeviceProbe.speechVerdict(Speech(1, 200, 300, 10, 1))
        )
        assertEquals(
            "the microphone hears a voice",
            MicDeviceProbe.speechVerdict(Speech(1, 100, 900, 10, 5))
        )
    }

    @Test
    fun aReadingIsOnTheBuiltInMicrophoneOnlyWhenItRoutedThere() {
        assertTrue(MicDeviceProbe.onBuiltIn(Reading(1, 500, AudioDeviceInfo.TYPE_BUILTIN_MIC)))
        assertFalse(MicDeviceProbe.onBuiltIn(Reading(1, 500, AudioDeviceInfo.TYPE_USB_DEVICE)))
        assertEquals(
            AudioDeviceInfo.TYPE_USB_DEVICE,
            MicDeviceProbe.typeOf(Device(AudioDeviceInfo.TYPE_USB_DEVICE, 3, "usb"))
        )
    }
}
