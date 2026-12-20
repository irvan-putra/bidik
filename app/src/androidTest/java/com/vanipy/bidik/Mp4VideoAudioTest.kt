package com.vanipy.bidik

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.IOException

/**
 * Mp4VideoAudio on a device: the picture of one file and the sound of another,
 * muxed into a third. Every dub and every louder copy takes this path and it
 * runs through the platform codecs, so it is proved here rather than in a JVM
 * test. The clips are encoded on the device in the test itself.
 */
@RunWith(AndroidJUnit4::class)
class Mp4VideoAudioTest {

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    private fun dir(): File {
        val d = File(context.getExternalFilesDir("mp4-evidence"), "videoaudio")
        d.mkdirs()
        return d
    }

    /** A video-only MP4: one second of AVC, no audio track. */
    private fun videoOnly(out: File) {
        out.parentFile?.mkdirs()
        out.delete()
        val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, W, H).apply {
            setInteger(
                MediaFormat.KEY_COLOR_FORMAT,
                MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible
            )
            setInteger(MediaFormat.KEY_BIT_RATE, 512000)
            setInteger(MediaFormat.KEY_FRAME_RATE, FPS)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
        }
        val encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        encoder.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        encoder.start()
        val muxer = MediaMuxer(out.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        var track = -1
        var started = false
        val info = MediaCodec.BufferInfo()
        var frames = 0
        var inputDone = false
        var outputDone = false
        while (!outputDone) {
            if (!inputDone) {
                val idx = encoder.dequeueInputBuffer(10000)
                if (idx >= 0) {
                    if (frames >= FRAMES) {
                        encoder.queueInputBuffer(
                            idx, 0, 0, frames * 1000000L / FPS,
                            MediaCodec.BUFFER_FLAG_END_OF_STREAM
                        )
                        inputDone = true
                    } else {
                        val image = encoder.getInputImage(idx)!!
                        val plane = image.planes[0]
                        val buffer = plane.buffer
                        for (i in 0 until buffer.capacity()) {
                            buffer.put(i, ((frames * 8) % 255).toByte())
                        }
                        encoder.queueInputBuffer(idx, 0, W * H * 3 / 2, frames * 1000000L / FPS, 0)
                        frames++
                    }
                }
            }
            val i = encoder.dequeueOutputBuffer(info, 10000)
            if (i == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                track = muxer.addTrack(encoder.outputFormat)
                muxer.start()
                started = true
            } else if (i >= 0) {
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) {
                    outputDone = true
                } else if (started && info.size > 0) {
                    muxer.writeSampleData(track, encoder.getOutputBuffer(i)!!, info)
                }
                encoder.releaseOutputBuffer(i, false)
            }
        }
        encoder.stop()
        encoder.release()
        muxer.stop()
        muxer.release()
    }

    /** An audio-only MP4: one second of AAC, no video track. */
    private fun audioOnly(out: File) {
        out.parentFile?.mkdirs()
        out.delete()
        val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, RATE, 1).apply {
            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            setInteger(MediaFormat.KEY_BIT_RATE, 96000)
        }
        val encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
        encoder.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        encoder.start()
        val muxer = MediaMuxer(out.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        var track = -1
        var started = false
        val info = MediaCodec.BufferInfo()
        var fed = 0L
        var inputDone = false
        var outputDone = false
        val total = RATE.toLong()
        while (!outputDone) {
            if (!inputDone) {
                val idx = encoder.dequeueInputBuffer(10000)
                if (idx >= 0) {
                    if (fed >= total) {
                        encoder.queueInputBuffer(
                            idx, 0, 0, total * 1000000L / RATE,
                            MediaCodec.BUFFER_FLAG_END_OF_STREAM
                        )
                        inputDone = true
                    } else {
                        val buf = encoder.getInputBuffer(idx)!!
                        buf.clear()
                        val samples = minOf(1024L, total - fed).toInt()
                        for (s in 0 until samples) {
                            buf.putShort(((s % 64) * 200 - 6400).toShort())
                        }
                        encoder.queueInputBuffer(idx, 0, samples * 2, fed * 1000000L / RATE, 0)
                        fed += samples
                    }
                }
            }
            val i = encoder.dequeueOutputBuffer(info, 10000)
            if (i == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                track = muxer.addTrack(encoder.outputFormat)
                muxer.start()
                started = true
            } else if (i >= 0) {
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) {
                    outputDone = true
                } else if (started && info.size > 0) {
                    muxer.writeSampleData(track, encoder.getOutputBuffer(i)!!, info)
                }
                encoder.releaseOutputBuffer(i, false)
            }
        }
        encoder.stop()
        encoder.release()
        muxer.stop()
        muxer.release()
    }

    @Test
    fun thePictureOfOneFileAndTheSoundOfAnotherMakeAThird() {
        val source = File(dir(), "source.mp4")
        val audio = File(dir(), "audio.mp4")
        val target = File(dir(), "combined.mp4")
        videoOnly(source)
        audioOnly(audio)

        val result = Mp4VideoAudio.copy(source, audio, target)

        assertTrue("no video samples were copied", result.videoSamples > 0)
        assertTrue("no audio samples were copied", result.audioSamples > 0)
        assertTrue("the combined file is empty", target.length() > 0)
        assertTrue("the source was emptied", source.length() > 0)
    }

    @Test(expected = IOException::class)
    fun aSourceWithNoVideoTrackIsRefused() {
        val source = File(dir(), "no-video.mp4")
        val audio = File(dir(), "no-video-audio.mp4")
        audioOnly(source)
        audioOnly(audio)

        Mp4VideoAudio.copy(source, audio, File(dir(), "refused-1.mp4"))
    }

    @Test(expected = IOException::class)
    fun aReplacementWithNoAudioTrackIsRefused() {
        val source = File(dir(), "no-audio-source.mp4")
        val audio = File(dir(), "no-audio-replacement.mp4")
        videoOnly(source)
        videoOnly(audio)

        Mp4VideoAudio.copy(source, audio, File(dir(), "refused-2.mp4"))
    }

    private companion object {
        const val W = 320
        const val H = 240
        const val FPS = 30
        const val FRAMES = 30
        const val RATE = 44100
    }
}
