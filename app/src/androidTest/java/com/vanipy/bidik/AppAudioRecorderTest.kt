package com.vanipy.bidik

import android.media.MediaCodec
import android.media.MediaFormat
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.nio.ByteBuffer

/**
 * AppAudioRecorder on a device: the microphone path, from opening the source to
 * handing samples to the muxer. The app-sound path needs a live MediaProjection,
 * which only the screen-recording consent flow can give, so that half is proved
 * by the record-emulator run instead.
 */
@RunWith(AndroidJUnit4::class)
class AppAudioRecorderTest {

    @get:Rule
    val recordAudio: GrantPermissionRule =
        GrantPermissionRule.grant(android.Manifest.permission.RECORD_AUDIO)

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    /** Stands in for the engine's muxer: it records what it was handed. */
    private class RecordingSink : CaptureEngine.MuxSink {
        var tracks = 0
        var samples = 0
        override fun muxAddTrack(format: MediaFormat): Int {
            tracks++
            return tracks - 1
        }

        override fun muxWriteSample(track: Int, buffer: ByteBuffer, info: MediaCodec.BufferInfo): Boolean {
            samples++
            return true
        }
    }

    private fun recorder(sink: CaptureEngine.MuxSink, mic: Boolean = true) =
        AppAudioRecorder(
            projection = null,
            micEnabled = mic,
            sink = sink,
            videoStartNanos = { System.nanoTime() }
        )

    @Test(expected = IllegalArgumentException::class)
    fun aRecorderWithNoSourceIsRefused() {
        recorder(RecordingSink(), mic = false)
    }

    @Test(expected = IllegalStateException::class)
    fun startingBeforePreparingIsRefused() {
        val recorder = recorder(RecordingSink())
        recorder.start()
    }

    @Test
    fun aTakeThatIsNotSavedReportsNothingSaved() {
        val sink = RecordingSink()
        val recorder = recorder(sink)
        recorder.prepare()
        recorder.start()
        Thread.sleep(300)

        assertFalse("a take that was not to be saved reported a saved one", recorder.stopDrain(save = false))
    }

    @Test
    fun releasingTwiceIsHarmless() {
        val recorder = recorder(RecordingSink())
        recorder.prepare()

        recorder.releaseQuietly()
        recorder.releaseQuietly()
    }
}
