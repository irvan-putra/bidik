package com.vanipy.bidik

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Mp4Trimmer on a device: a copy-cut needs a real container with real
 * keyframes, so the clip is encoded here with the platform codecs (AVC at
 * 30fps, a keyframe every second, AAC sound) and then cut.
 *
 * The clip builder here duplicates the one in Mp4VideoAudioTest. They should
 * be pulled into one helper when a third device test needs them.
 */
@RunWith(AndroidJUnit4::class)
class Mp4TrimmerTest {

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    private fun dir(): File {
        val d = File(context.getExternalFilesDir("mp4-evidence"), "trimmer")
        d.mkdirs()
        return d
    }

    /** Two seconds of AVC + AAC in one file: a real recording's shape. */
    private fun clip(out: File, seconds: Int = 2) {
        out.parentFile?.mkdirs()
        out.delete()
        val vFormat = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, W, H).apply {
            setInteger(
                MediaFormat.KEY_COLOR_FORMAT,
                MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible
            )
            setInteger(MediaFormat.KEY_BIT_RATE, 512000)
            setInteger(MediaFormat.KEY_FRAME_RATE, FPS)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
        }
        val video = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        video.configure(vFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        video.start()

        val aFormat = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, RATE, 1).apply {
            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            setInteger(MediaFormat.KEY_BIT_RATE, 96000)
        }
        val audio = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
        audio.configure(aFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        audio.start()

        val muxer = MediaMuxer(out.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        var vTrack = -1
        var aTrack = -1
        var started = false
        val vInfo = MediaCodec.BufferInfo()
        val aInfo = MediaCodec.BufferInfo()
        val totalFrames = seconds * FPS
        val totalSamples = seconds * RATE.toLong()
        var frames = 0
        var fed = 0L
        var vInDone = false
        var aInDone = false
        var vOutDone = false
        var aOutDone = false

        while (!vOutDone || !aOutDone) {
            if (!vInDone) {
                val idx = video.dequeueInputBuffer(5000)
                if (idx >= 0) {
                    if (frames >= totalFrames) {
                        video.queueInputBuffer(
                            idx, 0, 0, frames * 1000000L / FPS,
                            MediaCodec.BUFFER_FLAG_END_OF_STREAM
                        )
                        vInDone = true
                    } else {
                        val image = video.getInputImage(idx)!!
                        val buffer = image.planes[0].buffer
                        for (i in 0 until buffer.capacity()) {
                            buffer.put(i, ((frames / FPS) * 60 % 255).toByte())
                        }
                        video.queueInputBuffer(idx, 0, W * H * 3 / 2, frames * 1000000L / FPS, 0)
                        frames++
                    }
                }
            }
            if (!aInDone) {
                val idx = audio.dequeueInputBuffer(5000)
                if (idx >= 0) {
                    if (fed >= totalSamples) {
                        audio.queueInputBuffer(
                            idx, 0, 0, fed * 1000000L / RATE,
                            MediaCodec.BUFFER_FLAG_END_OF_STREAM
                        )
                        aInDone = true
                    } else {
                        val buf = audio.getInputBuffer(idx)!!
                        buf.clear()
                        val samples = minOf(1024L, totalSamples - fed).toInt()
                        for (s in 0 until samples) {
                            buf.putShort(((s % 64) * 200 - 6400).toShort())
                        }
                        audio.queueInputBuffer(idx, 0, samples * 2, fed * 1000000L / RATE, 0)
                        fed += samples
                    }
                }
            }

            if (!vOutDone) {
                val i = video.dequeueOutputBuffer(vInfo, 5000)
                if (i == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    vTrack = muxer.addTrack(video.outputFormat)
                } else if (i >= 0) {
                    if (vInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) {
                        vOutDone = true
                    } else if (vTrack >= 0 && vInfo.size > 0) {
                        if (!started && aTrack >= 0) {
                            muxer.start()
                            started = true
                        }
                        if (started) muxer.writeSampleData(vTrack, video.getOutputBuffer(i)!!, vInfo)
                    }
                    video.releaseOutputBuffer(i, false)
                }
            }
            if (!aOutDone) {
                val i = audio.dequeueOutputBuffer(aInfo, 5000)
                if (i == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    aTrack = muxer.addTrack(audio.outputFormat)
                } else if (i >= 0) {
                    if (aInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) {
                        aOutDone = true
                    } else if (aTrack >= 0 && aInfo.size > 0) {
                        if (!started && vTrack >= 0) {
                            muxer.start()
                            started = true
                        }
                        if (started) muxer.writeSampleData(aTrack, audio.getOutputBuffer(i)!!, aInfo)
                    }
                    audio.releaseOutputBuffer(i, false)
                }
            }
        }
        video.stop()
        video.release()
        audio.stop()
        audio.release()
        muxer.stop()
        muxer.release()
    }

    @Test
    fun theKeyframesOfARealClipAreReadable() {
        val source = File(dir(), "sync-source.mp4")
        clip(source)

        val points = Mp4Trimmer.syncPointsMs(source)

        assertTrue("no keyframes found in a 2s clip", points.size >= 2)
        assertEquals(0L, points.first())
        assertTrue("keyframes too far apart: ${points.toList()}", points[1] - points[0] in 800..1200)
    }

    @Test
    fun aCutKeepsTheSpanAndLandsOnAKeyframe() {
        val source = File(dir(), "cut-source.mp4")
        val target = File(dir(), "cut.mp4")
        clip(source)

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
        clip(source)

        val result = Mp4Trimmer.trim(source, 1200, 1900, target)

        assertTrue(
            "the cut started after the requested point: ${result.actualStartMs}",
            result.actualStartMs <= 1200
        )
        assertTrue("no video samples in the cut", result.videoSamples > 0)
    }

    @Test(expected = IllegalArgumentException::class)
    fun aSpanThatEndsBeforeItStartsIsRefused() {
        val source = File(dir(), "bad-source.mp4")
        clip(source)

        Mp4Trimmer.trim(source, 1000, 1000, File(dir(), "bad.mp4"))
    }

    @Test
    fun aStopRequestEndsTheCutEarly() {
        val source = File(dir(), "stop-source.mp4")
        val target = File(dir(), "stop.mp4")
        clip(source)

        val result = Mp4Trimmer.trim(source, 0, 1900, target, shouldStop = { true })

        // Whatever it wrote, it must not claim to have finished the whole span.
        assertTrue("a stopped cut claimed the full span: ${result.durationMs}", result.durationMs < 1900)
    }

    private companion object {
        const val W = 320
        const val H = 240
        const val FPS = 30
        const val RATE = 44100
    }
}
