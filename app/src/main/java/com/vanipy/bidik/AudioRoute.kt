package com.vanipy.bidik

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.AudioRecordingConfiguration

/**
 * What the phone would record from, as numbers and fixed names.
 *
 * Why this exists: his microphone reads dead in the dub and in the camera
 * probe, then recorded real audio the once, and he reports the same trouble
 * in another app entirely ("sometimes when i am using Duolingo, the app also
 * doesn't understand what i am talking about"). That is not a shape the app
 * can explain from levels alone. A dead microphone and a live microphone
 * that nothing is listening to produce the same 20-count reading, and only
 * the route tells them apart.
 *
 * Everything here is a name or a number: no free text reaches the log, and
 * the export allowlist carries this line's exact shape.
 */
internal object AudioRoute {

    /** A moment's view of the input path. */
    data class Snapshot(
        /** How many input devices the system offers right now. */
        val inputs: Int,
        /** Type of the device the recorder actually routed from, 0 when unknown. */
        val selected: Int,
        val bluetooth: Boolean,
        val wired: Boolean,
        val usb: Boolean,
        val sco: Boolean,
        val mode: Int,
        val micMute: Boolean,
        val volume: Int,
        val volumeMax: Int,
        /** Other apps recording at this moment. */
        val otherRecorders: Int,
        /** Sum of their client audio sources, so a call or an assistant shows up. */
        val otherSources: Int
    )

    /**
     * The line the export carries. Fixed shape, fixed vocabulary - the
     * allowlist in [DiagLog] matches exactly this.
     */
    fun detail(s: Snapshot): String =
        "inputs=${s.inputs} selected=${typeName(s.selected)}(${s.selected}) " +
            "bt=${s.bluetooth} wired=${s.wired} usb=${s.usb} sco=${s.sco} " +
            "mode=${s.mode} mute=${s.micMute} vol=${s.volume}/${s.volumeMax} " +
            "recs=${s.otherRecorders} recsrc=${s.otherSources}"

    /** Whether the input path changed between two readings. */
    fun changed(before: Snapshot, after: Snapshot): Boolean =
        before.inputs != after.inputs ||
            before.selected != after.selected ||
            before.bluetooth != after.bluetooth ||
            before.wired != after.wired ||
            before.usb != after.usb ||
            before.sco != after.sco

    /**
     * The plain sentence for the export: what was recorded from, and the one
     * thing that is most likely to be wrong, if any.
     */
    fun verdict(s: Snapshot): String = when {
        s.micMute -> "the system says the microphone is muted"
        s.sco -> "the phone is recording through a bluetooth headset"
        s.wired -> "the phone is recording through a wired headset"
        s.usb -> "the phone is recording through a usb microphone"
        s.selected != 0 && s.selected != AudioDeviceInfo.TYPE_BUILTIN_MIC ->
            "the recorder is not on the built-in microphone"
        s.inputs == 0 -> "the system offers no input device"
        else -> "the recorder is on the built-in microphone"
    }

    /** Short, stable names for the device types that matter here. */
    fun typeName(type: Int): String = when (type) {
        AudioDeviceInfo.TYPE_BUILTIN_MIC -> "builtin_mic"
        AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> "bt_sco"
        AudioDeviceInfo.TYPE_WIRED_HEADSET -> "wired_headset"
        AudioDeviceInfo.TYPE_USB_DEVICE -> "usb_device"
        AudioDeviceInfo.TYPE_USB_HEADSET -> "usb_headset"
        AudioDeviceInfo.TYPE_TELEPHONY -> "telephony"
        AudioDeviceInfo.TYPE_FM_TUNER -> "fm_tuner"
        0 -> "none"
        else -> "other"
    }

    /**
     * The AudioManager calls a snapshot needs, behind an interface. The
     * platform really does throw from these (a recorder holding the audio
     * service, a vendor build without the stream, a service that has gone
     * away), and every one of those throws has its own fallback below. On
     * a phone those arms run; in a test the only way to reach them is to
     * hand this a source that throws, so that is what it takes.
     */
    internal interface Source {
        fun inputDevices(): List<AudioDeviceInfo>
        fun recordingConfigurations(): List<AudioRecordingConfiguration>
        fun isBluetoothScoOn(): Boolean
        fun mode(): Int
        fun isMicrophoneMute(): Boolean
        fun streamVolume(): Int
        fun streamMaxVolume(): Int
    }

    private class ManagerSource(private val audio: AudioManager) : Source {
        override fun inputDevices(): List<AudioDeviceInfo> =
            audio.getDevices(AudioManager.GET_DEVICES_INPUTS).toList()

        override fun recordingConfigurations(): List<AudioRecordingConfiguration> =
            audio.activeRecordingConfigurations

        override fun isBluetoothScoOn(): Boolean = audio.isBluetoothScoOn
        override fun mode(): Int = audio.mode
        override fun isMicrophoneMute(): Boolean = audio.isMicrophoneMute
        override fun streamVolume(): Int = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
        override fun streamMaxVolume(): Int = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
    }

    /**
     * Reads the input path. [selectedType] is the device the recorder itself
     * reports, when a recorder is open; 0 when this is read before one is.
     */
    fun snapshot(context: Context, selectedType: Int = 0): Snapshot {
        val audio = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            ?: return Snapshot(0, selectedType, false, false, false, false, -1, false, -1, -1, 0, 0)
        return snapshot(ManagerSource(audio), selectedType)
    }

    /** The reading itself, over any source. */
    internal fun snapshot(source: Source, selectedType: Int = 0): Snapshot {
        val inputs = try {
            source.inputDevices()
        } catch (_: Exception) {
            emptyList()
        }
        var recorders = 0
        var sources = 0
        try {
            for (config in source.recordingConfigurations()) {
                recorders++
                sources += config.clientAudioSource
            }
        } catch (_: Exception) {
        }
        return Snapshot(
            inputs = inputs.size,
            selected = selectedType,
            bluetooth = inputs.any { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO },
            wired = inputs.any {
                it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                    it.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES
            },
            usb = inputs.any {
                it.type == AudioDeviceInfo.TYPE_USB_DEVICE ||
                    it.type == AudioDeviceInfo.TYPE_USB_HEADSET
            },
            sco = try {
                source.isBluetoothScoOn()
            } catch (_: Exception) {
                false
            },
            mode = try {
                source.mode()
            } catch (_: Exception) {
                -1
            },
            micMute = try {
                source.isMicrophoneMute()
            } catch (_: Exception) {
                false
            },
            volume = try {
                source.streamVolume()
            } catch (_: Exception) {
                -1
            },
            volumeMax = try {
                source.streamMaxVolume()
            } catch (_: Exception) {
                -1
            },
            otherRecorders = recorders,
            otherSources = sources
        )
    }
}
