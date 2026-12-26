package com.vanipy.bidik

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.nio.ByteBuffer
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The three real seams: the app's own audio and video work.
 *
 * `boostLoudness`, `gifExport` and `cleanSound` each default to the real thing -
 * AudioLoudness.boost, GifExporter.export with FrameDecoder.frameAt, and
 * SoundCleaner.clean - and a JVM has no codecs, so those defaults only run on a
 * device. Rather than store a recording in the repo, this test makes its own: two
 * seconds of a moving colour pattern with a silent AAC track, encoded by the
 * device's own encoders into the cache directory, then handed to each seam.
 *
 * Written but not yet run: there is no emulator on the machine that wrote it, so
 * this is proven by the CI emulator job and by nothing else yet. If a device
 * refuses a codec or a size, the failure names which one, so it is readable
 * rather than mysterious.
 */
@RunWith(AndroidJUnit4::class)
class MainActivityRealSeamsDeviceTest {

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    private class Sample(val data: ByteArray, val presentationTimeUs: Long, val flags: Int)

    /** Two seconds of colour with silence beside it, made by the device. */
    private fun makeFixture(): File {
        val out = File(context.cacheDir, "seam-fixture.mp4").apply { delete() }
        val videoSamples = encode(
            MediaFormat.MIMETYPE_VIDEO_AVC,
            MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, WIDTH, HEIGHT).apply {
                setInteger(
                    MediaFormat.KEY_COLOR_FORMAT,
                    MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible
                )
                setInteger(MediaFormat.KEY_BIT_RATE, 600_000)
                setInteger(MediaFormat.KEY_FRAME_RATE, FPS)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
            },
            FRAME_COUNT
        ) { frame ->
            // A frame that changes every frame, so the GIF decode has real work.
            val y = ByteArray(WIDTH * HEIGHT) { (frame * 7 + it) .toByte() }
            val uv = ByteArray(WIDTH * HEIGHT / 2) { 128.toByte() }
            y + uv
        }
        val audioSamples = encode(
            MediaFormat.MIMETYPE_AUDIO_AAC,
            MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, 44_100, 1).apply {
                setInteger(
                    MediaFormat.KEY_AAC_PROFILE,
                    MediaCodecInfo.CodecProfileLevel.AACObjectLC
                )
                setInteger(MediaFormat.KEY_BIT_RATE, 64_000)
                setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 8_192)
            },
            AUDIO_SAMPLE_COUNT
        ) {
            ByteArray(4_096)
        }
        val videoFormat = videoSamples.first
        val audioFormat = audioSamples.first
        val muxer = MediaMuxer(out.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        val videoTrack = muxer.addTrack(videoFormat)
        val audioTrack = muxer.addTrack(audioFormat)
        muxer.start()
        write(muxer, videoTrack, videoSamples.second)
        write(muxer, audioTrack, audioSamples.second)
        muxer.stop()
        muxer.release()
        return out
    }

    /** Encodes with the device's own codec, or fails saying which codec refused. */
    private fun encode(
        mime: String,
        format: MediaFormat,
        frames: Int,
        frameFor: (Int) -> ByteArray
    ): Pair<MediaFormat, List<Sample>> {
        val codec = try {
            MediaCodec.createEncoderByType(mime)
        } catch (e: Exception) {
            throw AssertionError("this device has no $mime encoder: ${e.message}", e)
        }
        codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        codec.start()
        val out = mutableListOf<Sample>()
        val info = MediaCodec.BufferInfo()
        var outputFormat: MediaFormat? = null
        try {
            for (frame in 0 until frames) {
                val index = codec.dequeueInputBuffer(10_000)
                if (index >= 0) {
                    val data = frameFor(frame)
                    val buffer = codec.getInputBuffer(index)!!
                    buffer.clear()
                    buffer.put(data)
                    codec.queueInputBuffer(
                        index, 0, data.size,
                        frame * 1_000_000L / if (mime == MediaFormat.MIMETYPE_AUDIO_AAC) 21 else FPS,
                        0
                    )
                }
                outputFormat = drain(codec, info, out, outputFormat, false) ?: outputFormat
            }
            val index = codec.dequeueInputBuffer(10_000)
            if (index >= 0) {
                codec.queueInputBuffer(index, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
            }
            // Bounded: an encoder that never reports the end of stream must fail
            // this test with a message, not hang the emulator job forever.
            var attempts = 0
            while (attempts < 200) {
                attempts++
                outputFormat = drain(codec, info, out, outputFormat, true) ?: outputFormat
                if (out.isNotEmpty() &&
                    (out.last().flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
                ) {
                    break
                }
            }
            if (attempts >= 200) {
                throw AssertionError("the $mime encoder never reported the end of stream")
            }
        } finally {
            codec.stop()
            codec.release()
        }
        val fmt = outputFormat
            ?: throw AssertionError("the $mime encoder produced no output format")
        return fmt to out
    }

    private fun drain(
        codec: MediaCodec,
        info: MediaCodec.BufferInfo,
        into: MutableList<Sample>,
        currentFormat: MediaFormat?,
        endOfStream: Boolean
    ): MediaFormat? {
        var format = currentFormat
        while (true) {
            val index = codec.dequeueOutputBuffer(info, if (endOfStream) 10_000 else 0)
            if (index == MediaCodec.INFO_TRY_AGAIN_LATER) return format
            if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                format = codec.outputFormat
                continue
            }
            if (index < 0) continue
            val buffer = codec.getOutputBuffer(index)!!
            buffer.position(info.offset)
            buffer.limit(info.offset + info.size)
            val data = ByteArray(info.size)
            buffer.get(data)
            if (info.size > 0) into += Sample(data, info.presentationTimeUs, info.flags)
            codec.releaseOutputBuffer(index, false)
            if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) return format
        }
    }

    private fun write(muxer: MediaMuxer, track: Int, samples: List<Sample>) {
        for (sample in samples) {
            val buffer = ByteBuffer.wrap(sample.data)
            val info = MediaCodec.BufferInfo().apply {
                set(0, sample.data.size, sample.presentationTimeUs, sample.flags)
            }
            muxer.writeSampleData(track, buffer, info)
        }
    }

    @Test
    fun theRealWorkSeamsRunOnARealRecording() {
        val source = makeFixture()
        assertTrue("the fixture has no bytes", source.length() > 1_000)
        val boostTarget = File(context.cacheDir, "seam-boosted.mp4").apply { delete() }
        val cleanTarget = File(context.cacheDir, "seam-cleaned.mp4").apply { delete() }
        val gifTarget = File(context.cacheDir, "seam.gif").apply { delete() }

        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val plan = activity.planLoudness(source)
                assertNotNull("the fixture has no loudness plan", plan)
                val boosted = activity.boostLoudness(source, boostTarget, 6.0) { _, _ -> }
                assertNotNull("the boost returned nothing", boosted)
                assertTrue("the boost wrote no file", boostTarget.length() > 0)

                val cleaned = activity.cleanSound(source, cleanTarget) { _, _ -> }
                assertNotNull("the cleaner returned nothing", cleaned)
                assertTrue("the cleaner wrote no file", cleanTarget.length() > 0)

                val gif = activity.gifExport(
                    source, 0L, 1_000L, gifTarget, ExportProgress("device test"), { false }
                )
                assertNotNull("the gif export returned nothing", gif)
                assertTrue("the gif export wrote no file", gifTarget.length() > 0)
            }
        }
        source.delete()
        boostTarget.delete()
        cleanTarget.delete()
        gifTarget.delete()
    }

    private companion object {
        const val WIDTH = 320
        const val HEIGHT = 240
        const val FPS = 30
        const val FRAME_COUNT = 60
        const val AUDIO_SAMPLE_COUNT = 86
    }
}
