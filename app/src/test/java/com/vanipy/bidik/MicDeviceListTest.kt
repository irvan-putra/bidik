package com.vanipy.bidik

import android.content.Context
import android.content.ContextWrapper
import android.media.AudioManager
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import org.robolectric.RobolectricTestRunner

/**
 * What the dub screen's diagnostics do when the audio service refuses.
 *
 * The happy path needs a real AudioDeviceInfo, which no host can fabricate, so it is measured on a
 * phone. The refusal is the half a host can prove, and it is the half that matters: a diagnostics
 * helper that takes the screen down with it, or that reports a platform failure as "this phone has
 * no inputs", is worse than no line at all.
 */
@RunWith(RobolectricTestRunner::class)
class MicDeviceListTest {

    /** The app's own context, with only the audio service swapped for one that throws. */
    private class AudioRefusingContext(base: Context, private val audio: AudioManager) :
        ContextWrapper(base) {
        override fun getSystemService(name: String): Any? =
            if (name == Context.AUDIO_SERVICE) audio else super.getSystemService(name)
    }

    @Test
    fun aRefusedAudioServiceIsAnsweredEmptyAndSaidSoInTheLog() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val audio = mock(AudioManager::class.java)
        `when`(audio.getDevices(AudioManager.GET_DEVICES_INPUTS))
            .thenThrow(IllegalStateException("the audio service refused"))
        val refusing = AudioRefusingContext(context, audio)

        val devices = MicDeviceList.devices(refusing)

        assertTrue("a refused audio service reported devices: $devices", devices.isEmpty())
        // The event is the evidence, not the detail: DiagLog's allowlist blanks a detail it does
        // not recognise to "[details omitted]", so the exception's own words never reach the log.
        // What separates a refusal from a phone with no inputs is that this event was written at
        // all, and it is written only from the catch.
        val tail = DiagLog.tail(context)
        assertTrue(
            "the refusal was not logged, so 'no inputs' and 'the service refused' look alike: " +
                "'$tail'",
            tail.contains("mic_inputs_failed")
        )
    }

    @Test
    fun aFailureWithNoMessageStillLogsTheEvent() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val audio = mock(AudioManager::class.java)
        // A platform exception is free to carry no message at all, and the log line appends one.
        `when`(audio.getDevices(AudioManager.GET_DEVICES_INPUTS)).thenThrow(IllegalStateException())
        val refusing = AudioRefusingContext(context, audio)

        val devices = MicDeviceList.devices(refusing)

        assertTrue("a refused audio service reported devices: $devices", devices.isEmpty())
        assertTrue(
            "the refusal with no message was not logged",
            DiagLog.tail(context).contains("mic_inputs_failed")
        )
    }
}
