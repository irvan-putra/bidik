package com.vanipy.bidik

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.CancellationException

/**
 * Mp4ExactTrimmer on a device: the re-encoding cut, the one that can start on
 * any frame instead of snapping back to a keyframe. It decodes and encodes
 * through the platform codecs, so it is proved here with a real clip.
 */
@RunWith(AndroidJUnit4::class)
class Mp4ExactTrimmerTest {

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    private fun dir(): File {
        val d = File(context.getExternalFilesDir("mp4-evidence"), "exact-trimmer")
        d.mkdirs()
        return d
    }

    @Test
    fun aCutStartsOnTheFrameThatWasAskedFor() {
        val source = File(dir(), "exact-source.mp4")
        val target = File(dir(), "exact.mp4")
        TestClips.avClip(source)

        val result = Mp4ExactTrimmer.trim(source, 700, 1300, target)

        assertTrue("no video samples in the cut", result.videoSamples > 0)
        assertTrue("the cut is empty", target.length() > 0)
        // 600ms asked for: unlike the copy-cut this does not snap to a keyframe.
        assertTrue(
            "the cut is not the span that was asked for: ${result.durationMs}",
            result.durationMs in 400..800
        )
        assertTrue("the source was emptied", source.length() > 0)
    }

    @Test
    fun theSoundOfTheKeptSpanComesWithIt() {
        val source = File(dir(), "audio-source.mp4")
        val target = File(dir(), "audio-cut.mp4")
        TestClips.avClip(source)

        val result = Mp4ExactTrimmer.trim(source, 0, 900, target)

        assertTrue("the cut lost its sound", result.audioSamples > 0)
    }

    @Test(expected = IllegalArgumentException::class)
    fun aSpanThatEndsBeforeItStartsIsRefused() {
        val source = File(dir(), "bad-source.mp4")
        TestClips.avClip(source)

        Mp4ExactTrimmer.trim(source, 800, 800, File(dir(), "bad.mp4"))
    }

    @Test(expected = CancellationException::class)
    fun aStopRequestCancelsTheCut() {
        val source = File(dir(), "stop-source.mp4")
        TestClips.avClip(source)

        Mp4ExactTrimmer.trim(source, 0, 1900, File(dir(), "stop.mp4"), shouldStop = { true })
    }
}
