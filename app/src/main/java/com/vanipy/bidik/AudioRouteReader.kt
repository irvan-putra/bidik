package com.vanipy.bidik

import android.content.Context
import android.media.AudioManager

/**
 * The half of [AudioRoute] that talks to the platform.
 *
 * Kept apart from the reading itself so the reading stays provable on a
 * JVM: the snapshot takes an [AudioRoute.Source], and everything a test
 * cannot build (AudioManager, the device list, the recording
 * configurations) lives here. This file needs a real audio service, so it
 * is listed in tools/device-only.txt and measured on the emulator.
 */
internal object AudioRouteReader {

    fun snapshot(context: Context, selectedType: Int = 0): AudioRoute.Snapshot {
        val audio = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            ?: return AudioRoute.Snapshot(
                0, selectedType, false, false, false, false, -1, false, -1, -1, 0, 0
            )
        return AudioRoute.snapshot(ManagerSource(audio), selectedType)
    }

    private class ManagerSource(private val audio: AudioManager) : AudioRoute.Source {
        override fun inputDeviceTypes(): List<Int> =
            audio.getDevices(AudioManager.GET_DEVICES_INPUTS).map { it.type }

        override fun recordingSources(): List<Int> =
            audio.activeRecordingConfigurations.map { it.clientAudioSource }

        override fun isBluetoothScoOn(): Boolean = audio.isBluetoothScoOn
        override fun mode(): Int = audio.mode
        override fun isMicrophoneMute(): Boolean = audio.isMicrophoneMute
        override fun streamVolume(): Int = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
        override fun streamMaxVolume(): Int = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
    }
}
