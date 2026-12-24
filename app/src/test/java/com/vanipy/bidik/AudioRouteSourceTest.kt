package com.vanipy.bidik

import android.media.AudioDeviceInfo
import android.media.AudioManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The reading's error arms. The platform throws from these calls in the
 * field - a recorder holding the audio service, a vendor build without the
 * stream, a service that has gone away - and each throw has its own
 * fallback. A source that throws is the only way to reach them, so that is
 * what these tests hand it, one arm at a time.
 */
class AudioRouteSourceTest {

    /** A source where every call works, until a test makes one fail. */
    private class Fake(
        var deviceTypes: List<Int> = emptyList(),
        var sources: List<Int> = emptyList(),
        var sco: Boolean = false,
        var modeValue: Int = AudioManager.MODE_NORMAL,
        var mute: Boolean = false,
        var volumeValue: Int = 7,
        var volumeMaxValue: Int = 15,
        var throwOn: String? = null
    ) : AudioRoute.Source {
        private fun check(what: String) {
            if (throwOn == what) throw IllegalStateException("$what is unavailable")
        }

        override fun inputDeviceTypes(): List<Int> {
            check("devices"); return deviceTypes
        }

        override fun recordingSources(): List<Int> {
            check("configurations"); return sources
        }

        override fun isBluetoothScoOn(): Boolean {
            check("sco"); return sco
        }

        override fun mode(): Int {
            check("mode"); return modeValue
        }

        override fun isMicrophoneMute(): Boolean {
            check("mute"); return mute
        }

        override fun streamVolume(): Int {
            check("volume"); return volumeValue
        }

        override fun streamMaxVolume(): Int {
            check("maxVolume"); return volumeMaxValue
        }
    }

    @Test
    fun aWorkingSourceIsReadAsItIs() {
        val s = AudioRoute.snapshot(Fake(modeValue = AudioManager.MODE_IN_CALL, mute = true), selectedType = 3)
        assertEquals(0, s.inputs)
        assertEquals(3, s.selected)
        assertEquals(AudioManager.MODE_IN_CALL, s.mode)
        assertTrue(s.micMute)
        assertEquals(7, s.volume)
        assertEquals(15, s.volumeMax)
    }

    @Test
    fun aDeviceListThatCannotBeReadIsNoInputs() {
        val s = AudioRoute.snapshot(Fake(throwOn = "devices"))
        assertEquals(0, s.inputs)
        assertFalse(s.bluetooth)
        assertEquals("the system offers no input device", AudioRoute.verdict(s))
    }

    @Test
    fun aRecorderListThatCannotBeReadIsNoOtherRecorders() {
        val s = AudioRoute.snapshot(Fake(throwOn = "configurations"))
        assertEquals(0, s.otherRecorders)
        assertEquals(0, s.otherSources)
    }

    @Test
    fun eachUnreadableFieldFallsBackOnItsOwn() {
        val sco = AudioRoute.snapshot(Fake(throwOn = "sco"))
        assertFalse(sco.sco)

        val mode = AudioRoute.snapshot(Fake(throwOn = "mode"))
        assertEquals(-1, mode.mode)

        val mute = AudioRoute.snapshot(Fake(throwOn = "mute"))
        assertFalse(mute.micMute)

        val volume = AudioRoute.snapshot(Fake(throwOn = "volume"))
        assertEquals(-1, volume.volume)
        assertEquals(15, volume.volumeMax)

        val max = AudioRoute.snapshot(Fake(throwOn = "maxVolume"))
        assertEquals(7, max.volume)
        assertEquals(-1, max.volumeMax)
    }

    @Test
    fun everyInputDeviceKindIsRecognised() {
        val bt = AudioRoute.snapshot(Fake(deviceTypes = listOf(AudioDeviceInfo.TYPE_BLUETOOTH_SCO)))
        assertTrue(bt.bluetooth)

        val wired = AudioRoute.snapshot(Fake(deviceTypes = listOf(AudioDeviceInfo.TYPE_WIRED_HEADPHONES)))
        assertTrue(wired.wired)

        val headset = AudioRoute.snapshot(Fake(deviceTypes = listOf(AudioDeviceInfo.TYPE_WIRED_HEADSET)))
        assertTrue(headset.wired)

        val usb = AudioRoute.snapshot(Fake(deviceTypes = listOf(AudioDeviceInfo.TYPE_USB_HEADSET)))
        assertTrue(usb.usb)

        val usbDevice = AudioRoute.snapshot(Fake(deviceTypes = listOf(AudioDeviceInfo.TYPE_USB_DEVICE)))
        assertTrue(usbDevice.usb)

        val builtin = AudioRoute.snapshot(Fake(deviceTypes = listOf(AudioDeviceInfo.TYPE_BUILTIN_MIC)))
        assertFalse(builtin.bluetooth || builtin.wired || builtin.usb)
        assertEquals(1, builtin.inputs)
    }

    @Test
    fun otherRecordersAreCountedWithTheirSources() {
        val s = AudioRoute.snapshot(Fake(sources = listOf(3, 5, 7)))
        assertEquals(3, s.otherRecorders)
        assertEquals(15, s.otherSources)
    }

    @Test
    fun theSourceIsReadTheWayTheAppReadsIt() {
        // The app calls snapshot(context) and lets selectedType default:
        // exercise that shape so the bridge is not left dark.
        val s = AudioRoute.snapshot(Fake())
        assertEquals(0, s.selected)
        assertFalse(s.sco)
    }
}
