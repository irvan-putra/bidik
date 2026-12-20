package com.vanipy.bidik

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * DubMuxer on a device: the original picture with a freshly recorded take as
 * its one audio track. The take is real PCM in a real DubSpool and the picture
 * is a real clip, so this drives the AAC encode and the mux end to end.
 */
@RunWith(AndroidJUnit4::class)
class DubMuxerTest {

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    private fun dir(): File {
        val d = File(context.getExternalFilesDir("mp4-evidence"), "dub")
        d.mkdirs()
        return d
    }

    /** A spool holding a take at the given loudness, one second long. */
    private fun take(name: String, amplitude: Int): DubSpool {
        val spool = DubSpool(File(dir(), name))
        val frames = DubTimeline.SAMPLE_RATE
        val pcm = ShortArray(frames * spool.channels) { i ->
            if (i % 2 == 0) amplitude.toShort() else (-amplitude).toShort()
        }
        spool.writeAtBytes(0, pcm, frames)
        return spool
    }

    @Test
    fun theTakeBecomesTheFilesOnlyAudioTrack() {
        val source = File(dir(), "source.mp4")
        TestClips.avClip(source)
        val spool = take("take.pcm", 8000)
        val target = File(dir(), "dubbed.mp4")

        val result = DubMuxer.dub(source, spool, target)

        assertTrue("no video samples were copied", result.videoSamples > 0)
        assertTrue("the take did not become the audio track", result.audioSamples > 0)
        assertTrue("the dubbed file is empty", target.length() > 0)
        assertTrue("the duration is missing: ${result.durationMs}", result.durationMs > 0)
        assertTrue("the level line says nothing: '${result.levelLine()}'", result.levelLine().isNotBlank())
        spool.close()
    }

    @Test
    fun aBoostedDubReportsTheGainItApplied() {
        val source = File(dir(), "quiet-source.mp4")
        TestClips.avClip(source)
        val spool = take("quiet.pcm", 400)
        val target = File(dir(), "boosted.mp4")

        val result = DubMuxer.dub(source, spool, target, boost = true)

        assertTrue("a quiet take was not made louder: ${result.gainDb} dB", result.gainDb > 0.0)
        assertTrue("the boosted dub is empty", target.length() > 0)
        assertTrue("no audio in the boosted dub", result.audioSamples > 0)
        spool.close()
    }

    @Test
    fun thePeakOfATakeIsTheLoudestSample() {
        val spool = take("peak.pcm", 8000)

        val peak = DubMuxer.spoolPeak(spool)

        assertEquals(8000.0 / Short.MAX_VALUE, peak, 0.01)
        spool.close()
    }

    @Test(expected = IllegalArgumentException::class)
    fun anEmptyTakeIsRefused() {
        val source = File(dir(), "empty-source.mp4")
        TestClips.avClip(source)
        val spool = DubSpool(File(dir(), "empty.pcm"))

        DubMuxer.dub(source, spool, File(dir(), "nothing.mp4"))
    }
}
