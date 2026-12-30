package com.vanipy.bidik

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import java.io.File

/**
 * Real clips for the device tests: encoded with the platform codecs, so a
 * test cuts and muxes the same container shape a recording has - AVC at
 * 30fps with a keyframe every second, and AAC sound.
 */
object TestClips {

    /**
     * A clip that cannot be built has to say so, and say where.
     *
     * A builder that throws a bare null-pointer or a codec exception reads downstream as "the decoder
     * produced no frame", which blames the code under test for a clip that never existed - and did, in run
     * 52649149034, where two FrameDecoder tests failed with "no frame was decoded" and the real fault was
     * upstream in this file. Every stage a clip is built from names itself now.
     */
    private fun <T> stage(what: String, block: () -> T): T =
        try {
            block()
        } catch (e: Throwable) {
            throw IllegalStateException(
                "TestClips: a clip could not be built at '" + what + "': " +
                    e.javaClass.simpleName + ": " + e.message,
                e
            )
        }

    const val W = 320
    const val H = 240
    const val FPS = 30
    const val FRAMES = 30
    const val RATE = 44100

    /** Two seconds of AVC + AAC in one file: a real recording's shape. */
    fun avClip(out: File, seconds: Int = 2) {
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
        val video = stage("avClip video encoder") {
            MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        }
        stage("avClip video configure") {
            video.configure(vFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        }
        stage("avClip video start") { video.start() }

        val aFormat = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, RATE, 1).apply {
            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            setInteger(MediaFormat.KEY_BIT_RATE, 96000)
        }
        val audio = stage("avClip audio encoder") {
            MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
        }
        stage("avClip audio configure") {
            audio.configure(aFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        }
        stage("avClip audio start") { audio.start() }

        val muxer = stage("avClip muxer") {
            MediaMuxer(out.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        }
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
                        val image = video.getInputImage(idx)
                            ?: throw IllegalStateException(
                                "TestClips: the video encoder handed back no input image for buffer " + idx
                            )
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


    /**
     * An audio-only MP4: AAC sound and no video track at all.
     *
     * The other two builders both carry a video track, so nothing in the suite could hand a decoder a
     * file that has no picture in it - the state a voice memo or a sound-only screen recording creates.
     */
    fun audioOnly(out: File, seconds: Int = 2) {
        out.parentFile?.mkdirs()
        out.delete()
        val aFormat = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, RATE, 1).apply {
            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            setInteger(MediaFormat.KEY_BIT_RATE, 96000)
        }
        val audio = stage("audioOnly encoder") {
            MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
        }
        stage("audioOnly configure") {
            audio.configure(aFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        }
        stage("audioOnly start") { audio.start() }

        val muxer = stage("audioOnly muxer") {
            MediaMuxer(out.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        }
        var aTrack = -1
        var started = false
        val aInfo = MediaCodec.BufferInfo()
        val totalSamples = seconds * RATE.toLong()
        var fed = 0L
        var aInDone = false
        var aOutDone = false

        while (!aOutDone) {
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
            val i = audio.dequeueOutputBuffer(aInfo, 5000)
            if (i == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                aTrack = muxer.addTrack(audio.outputFormat)
                muxer.start()
                started = true
            } else if (i >= 0) {
                if (aInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) {
                    aOutDone = true
                } else if (started && aTrack >= 0 && aInfo.size > 0) {
                    muxer.writeSampleData(aTrack, audio.getOutputBuffer(i)!!, aInfo)
                }
                audio.releaseOutputBuffer(i, false)
            }
        }
        audio.stop()
        audio.release()
        muxer.stop()
        muxer.release()
    }

    /** A video-only MP4: one second of AVC, no audio track. */
    fun videoOnly(out: File) {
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
        val encoder = stage("videoOnly encoder") {
            MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        }
        stage("videoOnly configure") {
            encoder.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        }
        stage("videoOnly start") { encoder.start() }
        val muxer = stage("videoOnly muxer") {
            MediaMuxer(out.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        }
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
                        val image = encoder.getInputImage(idx)
                            ?: throw IllegalStateException(
                                "TestClips: the video encoder handed back no input image for buffer " + idx
                            )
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

}
