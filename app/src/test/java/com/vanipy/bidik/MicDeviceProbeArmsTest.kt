package com.vanipy.bidik

import android.media.AudioDeviceInfo
import android.media.MediaRecorder
import com.vanipy.bidik.MicDeviceProbe.Device
import com.vanipy.bidik.MicDeviceProbe.Reading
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
    fun aReadingIsOnTheBuiltInMicrophoneOnlyWhenItRoutedThere() {
        assertTrue(MicDeviceProbe.onBuiltIn(Reading(1, 500, AudioDeviceInfo.TYPE_BUILTIN_MIC)))
        assertFalse(MicDeviceProbe.onBuiltIn(Reading(1, 500, AudioDeviceInfo.TYPE_USB_DEVICE)))
        assertEquals(
            AudioDeviceInfo.TYPE_USB_DEVICE,
            MicDeviceProbe.typeOf(Device(AudioDeviceInfo.TYPE_USB_DEVICE, 3, "usb"))
        )
    }

    @Test
    fun anUnderscoreInADeviceNameIsKept() {
        // The allowlist keeps underscores: they are how Android names its own
        // inputs ("Built_In_Mic"), so dropping one would rewrite a real device.
        assertEquals("Built_In_Mic", MicDeviceProbe.safeName("Built_In_Mic"))
    }

    @Test
    fun aReportedDeviceIsDescribedWithItsTypeIdAndSafeName() {
        val device = MicDeviceProbe.describe(AudioDeviceInfo.TYPE_USB_DEVICE, 12, "USB Mic / 2")
        assertEquals(AudioDeviceInfo.TYPE_USB_DEVICE, device.type)
        assertEquals(12, device.id)
        // The name goes through the same allowlist the export uses, so this is
        // the shipped mapping and not a copy of it.
        assertEquals("USB Mic 2", device.name)
    }
}
