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

    /**
     * The screen's detail lines for this phone's inputs, as its diagnostics show them.
     *
     * Here for the same reason as [devices]: the mapping needs a real AudioDeviceInfo, so
     * a default sitting in the dub screen's file could never be reached on a JVM.
     */
    internal val details: (Context) -> List<String> = { context ->
        devices(context).map { MicDeviceProbe.deviceDetail(it) }
    }

    fun devices(context: Context): List<MicDeviceProbe.Device> {
        val audio = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            ?: return emptyList()
        return try {
            audio.getDevices(AudioManager.GET_DEVICES_INPUTS).map { info ->
                MicDeviceProbe.describe(info.type, info.id, info.productName.toString())
            }
        } catch (e: Exception) {
            // A diagnostics helper that lists the phone's inputs must not take
            // the dub screen down with it, and it must not pretend a platform
            // failure is an empty list either: the throwable is logged, so the
            // difference between "no inputs" and "the service refused" is
            // visible in the same log the device lines go to.
            DiagLog.log(context, "dub", "mic_inputs_failed",
                detail = DiagLog.errorCategory(e) + ": " + (e.message ?: ""))
            emptyList()
        }
    }
}
