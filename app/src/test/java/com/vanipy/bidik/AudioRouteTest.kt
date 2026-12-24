package com.vanipy.bidik

import android.app.Application
import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The input-path reading: the sentence the export carries, what counts as a
 * change, the stable device names, and the snapshot itself. Robolectric
 * gives a real AudioManager, so the reading is exercised without a phone.
 */
@RunWith(RobolectricTestRunner::class)
class AudioRouteTest {

    private val context: Application = ApplicationProvider.getApplicationContext()

    private fun snap(
        inputs: Int = 1,
        selected: Int = AudioDeviceInfo.TYPE_BUILTIN_MIC,
        bluetooth: Boolean = false,
        wired: Boolean = false,
        usb: Boolean = false,
        sco: Boolean = false,
        mode: Int = AudioManager.MODE_NORMAL,
        micMute: Boolean = false,
        volume: Int = 7,
        volumeMax: Int = 15,
        otherRecorders: Int = 0,
        otherSources: Int = 0
    ) = AudioRoute.Snapshot(
        inputs, selected, bluetooth, wired, usb, sco, mode, micMute,
        volume, volumeMax, otherRecorders, otherSources
    )

    @Test
    fun theExportLineHasAFixedShape() {
        assertEquals(
            "inputs=1 selected=builtin_mic(${AudioDeviceInfo.TYPE_BUILTIN_MIC}) " +
                "bt=false wired=false usb=false sco=false " +
                "mode=0 mute=false vol=7/15 recs=0 recsrc=0",
            AudioRoute.detail(snap())
        )
        assertEquals(
            "inputs=0 selected=none(0) bt=true wired=true usb=true sco=true " +
                "mode=3 mute=true vol=-1/-1 recs=2 recsrc=5",
            AudioRoute.detail(
                snap(
                    inputs = 0, selected = 0, bluetooth = true, wired = true, usb = true,
                    sco = true, mode = 3, micMute = true, volume = -1, volumeMax = -1,
                    otherRecorders = 2, otherSources = 5
                )
            )
        )
    }

    @Test
    fun anyInputPathFieldChangingCountsAsAChange() {
        val base = snap()
        assertFalse(AudioRoute.changed(base, snap()))
        assertTrue(AudioRoute.changed(base, snap(inputs = 2)))
        assertTrue(AudioRoute.changed(base, snap(selected = AudioDeviceInfo.TYPE_BLUETOOTH_SCO)))
        assertTrue(AudioRoute.changed(base, snap(bluetooth = true)))
        assertTrue(AudioRoute.changed(base, snap(wired = true)))
        assertTrue(AudioRoute.changed(base, snap(usb = true)))
        assertTrue(AudioRoute.changed(base, snap(sco = true)))
        // Volume and mode are not the path: a volume change is not a route change.
        assertFalse(AudioRoute.changed(base, snap(volume = 3, mode = AudioManager.MODE_IN_CALL)))
    }

    @Test
    fun theVerdictNamesTheMostLikelyProblemFirst() {
        assertEquals(
            "the system says the microphone is muted",
            AudioRoute.verdict(snap(micMute = true, sco = true))
        )
        assertEquals(
            "the phone is recording through a bluetooth headset",
            AudioRoute.verdict(snap(sco = true, wired = true))
        )
        assertEquals(
            "the phone is recording through a wired headset",
            AudioRoute.verdict(snap(wired = true, usb = true))
        )
        assertEquals(
            "the phone is recording through a usb microphone",
            AudioRoute.verdict(snap(usb = true))
        )
        assertEquals(
            "the recorder is not on the built-in microphone",
            AudioRoute.verdict(snap(selected = AudioDeviceInfo.TYPE_USB_DEVICE))
        )
        assertEquals(
            "the system offers no input device",
            AudioRoute.verdict(snap(inputs = 0, selected = 0))
        )
        assertEquals(
            "the recorder is on the built-in microphone",
            AudioRoute.verdict(snap())
        )
    }

    @Test
    fun theDeviceNamesAreStable() {
        assertEquals("builtin_mic", AudioRoute.typeName(AudioDeviceInfo.TYPE_BUILTIN_MIC))
        assertEquals("bt_sco", AudioRoute.typeName(AudioDeviceInfo.TYPE_BLUETOOTH_SCO))
        assertEquals("wired_headset", AudioRoute.typeName(AudioDeviceInfo.TYPE_WIRED_HEADSET))
        assertEquals("usb_device", AudioRoute.typeName(AudioDeviceInfo.TYPE_USB_DEVICE))
        assertEquals("usb_headset", AudioRoute.typeName(AudioDeviceInfo.TYPE_USB_HEADSET))
        assertEquals("telephony", AudioRoute.typeName(AudioDeviceInfo.TYPE_TELEPHONY))
        assertEquals("fm_tuner", AudioRoute.typeName(AudioDeviceInfo.TYPE_FM_TUNER))
        assertEquals("none", AudioRoute.typeName(0))
        assertEquals("other", AudioRoute.typeName(12345))
    }

    @Test
    fun aContextWithoutAnAudioServiceReadsAsAnEmptyPath() {
        // getSystemService can answer null (a service that has gone away, a
        // build without the audio feature). That is not a crash: it is no
        // inputs, no readings, and a verdict that says so.
        val bare = object : android.content.ContextWrapper(context) {
            override fun getSystemService(name: String): Any? = null
        }
        val s = AudioRouteReader.snapshot(bare, selectedType = 0)
        assertEquals(0, s.inputs)
        assertEquals(-1, s.mode)
        assertEquals(-1, s.volume)
        assertEquals("the system offers no input device", AudioRoute.verdict(s))
    }

    @Test
    fun theSnapshotReadsTheSystemAsItIs() {
        val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        audio.mode = AudioManager.MODE_IN_COMMUNICATION
        audio.isMicrophoneMute = true

        val s = AudioRouteReader.snapshot(context, selectedType = AudioDeviceInfo.TYPE_BUILTIN_MIC)
        assertEquals(AudioDeviceInfo.TYPE_BUILTIN_MIC, s.selected)
        assertEquals(AudioManager.MODE_IN_COMMUNICATION, s.mode)
        assertTrue(s.micMute)
        assertFalse(s.sco)
        assertEquals(0, s.otherRecorders)
        assertEquals(0, s.otherSources)
        // The export line and the sentence both come out of the same reading.
        assertTrue(AudioRoute.detail(s).startsWith("inputs="))
        assertEquals("the system says the microphone is muted", AudioRoute.verdict(s))
    }
}
