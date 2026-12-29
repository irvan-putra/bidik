package com.vanipy.bidik

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.IOException

/**
 * Mp4Trimmer on a device: a copy-cut needs a real container with real
 * keyframes, so the clip is encoded here with the platform codecs (AVC at
 * 30fps, a keyframe every second, AAC sound) and then cut.
 *
 * The clip comes from TestClips, the same builder the other device tests use.
 */
@RunWith(AndroidJUnit4::class)
class Mp4TrimmerTest {

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    private fun dir(): File {
        val d = File(context.getExternalFilesDir("mp4-evidence"), "trimmer")
        d.mkdirs()
        return d
    }

    @Test
    fun theKeyframesOfARealClipAreReadable() {
        val source = File(dir(), "sync-source.mp4")
        TestClips.avClip(source)

        val points = Mp4Trimmer.syncPointsMs(source)

        assertTrue("no keyframes found in a 2s clip", points.size >= 2)
        assertEquals(0L, points.first())
        assertTrue("keyframes too far apart: ${points.toList()}", points[1] - points[0] in 800..1200)
    }

    @Test
    fun aCutKeepsTheSpanAndLandsOnAKeyframe() {
        val source = File(dir(), "cut-source.mp4")
        val target = File(dir(), "cut.mp4")
        TestClips.avClip(source)

        val result = Mp4Trimmer.trim(source, 0, 1500, target)

        assertTrue("no video samples in the cut", result.videoSamples > 0)
        assertTrue("no audio samples in the cut", result.audioSamples > 0)
        assertTrue("the cut is empty", target.length() > 0)
        assertEquals(0L, result.actualStartMs)
        assertTrue("the cut is longer than asked: ${result.durationMs}", result.durationMs <= 1600)
    }

    @Test
    fun aCutThatStartsMidClipSnapsBackToTheKeyframeBefore() {
        val source = File(dir(), "snap-source.mp4")
        val target = File(dir(), "snap.mp4")
        TestClips.avClip(source)

        val result = Mp4Trimmer.trim(source, 1200, 1900, target)

        assertTrue(
            "the cut started after the requested point: ${result.actualStartMs}",
            result.actualStartMs <= 1200
        )
        assertTrue("no video samples in the cut", result.videoSamples > 0)
    }

    @Test
    fun aSpanPastTheEndOfTheClipIsRefused() {
        val source = File(dir(), "past-the-end.mp4")
        val target = File(dir(), "never-written.mp4")
        TestClips.avClip(source)

        // Two seconds of clip, asked for a span well after it ends: the handles can be dragged past
        // the end of a clip whose length was read before the cut, and this guard is what stops an
        // empty file being handed back as a finished cut.
        val failure = try {
            Mp4Trimmer.trim(source, 5_000, 6_000, target)
            null
        } catch (e: IOException) {
            e
        }

        assertNotNull("a span past the end was cut instead of refused", failure)
        assertTrue(
            "the refusal does not say there were no frames: '${failure!!.message}'",
            failure.message.orEmpty().contains("no frames in that span")
        )
        assertFalse("a refused cut left a file behind", target.exists())
    }

    @Test
    fun aVideoOnlyClipIsCopiedWithoutWaitingForSound() {
        val source = File(dir(), "no-sound.mp4")
        val target = File(dir(), "no-sound-cut.mp4")
        TestClips.videoOnly(source)

        val result = Mp4Trimmer.trim(source, 0, 900, target)

        assertTrue("no video samples in the cut", result.videoSamples > 0)
        assertEquals("a clip with no sound reported sound", 0, result.audioSamples)
        assertTrue("the cut is empty", target.length() > 0)
    }

    @Test(expected = IllegalArgumentException::class)
    fun aSpanThatEndsBeforeItStartsIsRefused() {
        val source = File(dir(), "bad-source.mp4")
        TestClips.avClip(source)

        Mp4Trimmer.trim(source, 1000, 1000, File(dir(), "bad.mp4"))
    }

    @Test(expected = java.util.concurrent.CancellationException::class)
    fun aStopRequestCancelsTheCut() {
        val source = File(dir(), "stop-source.mp4")
        val target = File(dir(), "stop.mp4")
        TestClips.avClip(source)

        // A cancelled export must say so rather than hand back a half-written
        // clip that looks like a finished one.
        Mp4Trimmer.trim(source, 0, 1900, target, shouldStop = { true })
    }

}
