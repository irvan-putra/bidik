package com.vanipy.bidik

import android.content.Context
import android.media.AudioManager

/**
 * The phone's input devices, read off the audio service.
 *
 * Split out of [MicDeviceProbe] because no JVM can build one of these: the
 * framework keeps a device's fields in a single private field, so a test cannot
 * fabricate an AudioDeviceInfo to feed the mapping, and a seam that handed one in
 * would only ever be fed by a phone. This half is measured on a phone, through
 * the dub screen's diagnostics, by DubResultAndLandscapeDeviceTest.
 *
 * The mapping it calls is [MicDeviceProbe.describe] - the shipped one, not a
 * copy - so the JVM tests on describe cover what this file does with a device.
 */
internal object MicDeviceList {

    fun devices(context: Context): List<MicDeviceProbe.Device> {
        val audio = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            ?: return emptyList()
        return try {
            audio.getDevices(AudioManager.GET_DEVICES_INPUTS).map { info ->
                MicDeviceProbe.describe(info.type, info.id, info.productName.toString())
            }
        } catch (_: IllegalStateException) {
            // A dead audio service is the failure a person can reach here, and an
            // instrumented run tears services down under itself. Anything else is
            // a bug in this file and has to surface rather than read as "the
            // phone has no inputs".
            emptyList()
        }
    }
}
