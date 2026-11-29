package com.vanipy.bidik

import android.media.Image
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer

/**
 * Cuts a span out of a recording at the exact requested frames by
 * re-encoding: the selected frames are decoded and encoded again, so
 * the clip can start on any frame, not just a keyframe. This costs
 * time (roughly the clip's length on a low-end phone) and one
 * generation of quality; [Mp4Trimmer] is the fast, lossless
 * alternative whose start snaps to the nearest earlier keyframe.
 *
 * The pipeline is decoder (byte buffers) -> plane copy -> encoder
 * (byte buffers): the decoder's YUV output image is copied plane by
 * plane into the encoder's input image, honoring each side's strides.
 * A decoder-to-encoder-surface pipeline was tried first and stalled on
 * the CI emulator's software codecs; buffer-mode codecs are the
 * primitives the rest of the app and its tests already rely on. Frame
 * timestamps are rebased to the first kept frame, so a
 * variable-frame-rate recording stays variable-frame-rate. The audio
 * side, when the recording has one, is copied without decoding from
 * the same zero point, so sound and picture stay in sync.
 *
 * The source file is never modified.
 */
object Mp4ExactTrimmer {

    data class Result(
        /** Timestamp of the last written video sample, ms into the clip. */
        val durationMs: Long,
        val videoSamples: Int,
        val audioSamples: Int,
    )

    fun trim(
        source: File,
        startMs: Long,
        endMs: Long,
        target: File,
        onProgress: ((doneMs: Long, totalMs: Long) -> Unit)? = null,
    ): Result {
        require(startMs >= 0 && endMs > startMs) { "start/end need end after start" }
        val startUs = startMs * 1000L
        val endUs = endMs * 1000L

        // Track discovery pass.
        val probe = MediaExtractor()
        var videoIndex = -1
        var audioIndex = -1
        var videoFormat: MediaFormat? = null
        var audioFormat: MediaFormat? = null
        try {
            probe.setDataSource(source.absolutePath)
            for (i in 0 until probe.trackCount) {
                val f = probe.getTrackFormat(i)
                val mime = f.getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("video/") && videoIndex < 0) {
                    videoIndex = i
                    videoFormat = f
                } else if (mime.startsWith("audio/") && audioIndex < 0) {
                    audioIndex = i
                    audioFormat = f
                }
            }
        } finally {
            probe.release()
        }
        if (videoIndex < 0 || videoFormat == null) {
            throw IOException("no video track in this recording")
        }
        val width = videoFormat.getInteger(MediaFormat.KEY_WIDTH)
        val height = videoFormat.getInteger(MediaFormat.KEY_HEIGHT)
        val mime = videoFormat.getString(MediaFormat.KEY_MIME)!!

        // Keep audio only when at least one sample lands in the kept
        // range: an empty track can make muxer.stop() fail on some
        // devices.
        val keepAudio = audioIndex >= 0 && audioFormat != null && run {
            val audio = MediaExtractor()
            try {
                audio.setDataSource(source.absolutePath)
                audio.selectTrack(audioIndex)
                audio.seekTo(startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
                var found = false
                while (true) {
                    val pts = audio.sampleTime
                    if (pts < 0 || pts >= endUs) break
                    if (pts >= startUs) { found = true; break }
                    if (!audio.advance()) break
                }
                found
            } finally {
                audio.release()
            }
        }

        target.parentFile?.mkdirs()
        target.delete()

        val encoderFormat = MediaFormat.createVideoFormat(mime, width, height).apply {
            setInteger(
                MediaFormat.KEY_COLOR_FORMAT,
                MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible
            )
            setInteger(MediaFormat.KEY_BIT_RATE, RecordingStore.videoBitRate(width, height))
            setInteger(MediaFormat.KEY_FRAME_RATE, CaptureEngine.FRAME_RATE)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
        }
        val encoder = MediaCodec.createEncoderByType(mime)
        encoder.configure(encoderFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        encoder.start()

        val videoExtractor = MediaExtractor()
        val decoder = try {
            videoExtractor.setDataSource(source.absolutePath)
            videoExtractor.selectTrack(videoIndex)
            videoExtractor.seekTo(startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            val d = MediaCodec.createDecoderByType(mime)
            d.configure(videoFormat, null, null, 0)
            d.start()
            d
        } catch (e: Exception) {
            try { encoder.stop() } catch (_: Exception) { }
            encoder.release()
            videoExtractor.release()
            throw e
        }

        val muxer = MediaMuxer(target.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        var stopped = false
        var videoSamples = 0
        var audioSamples = 0
        var lastVideoUs = -1L
        try {
            var muxVideo = -1
            val muxAudio = if (keepAudio) muxer.addTrack(audioFormat!!) else -1
            var muxerStarted = false

            var decoderEosQueued = false
            var decoderEosSeen = false
            var encoderEosQueued = false
            var encoderDone = false
            var baseUs = -1L
            val inInfo = MediaCodec.BufferInfo()
            val outInfo = MediaCodec.BufferInfo()
            val readBuffer = ByteBuffer.allocateDirect(2 * 1024 * 1024)
            // Hard stall bound: a wedged codec must fail loudly with the
            // loop state, never hang the caller.
            val stallDeadlineMs = System.currentTimeMillis() + 120_000L

            while (!encoderDone) {
                if (System.currentTimeMillis() > stallDeadlineMs) {
                    throw IOException(
                        "exact trim stalled " +
                            "(fed=$decoderEosQueued decoderDone=$decoderEosSeen " +
                            "eosQueued=$encoderEosQueued frames=$videoSamples baseUs=$baseUs)"
                    )
                }
                // Feed the decoder from the seek point until the first
                // sample at or past the end, then queue EOS.
                if (!decoderEosQueued) {
                    val inIdx = decoder.dequeueInputBuffer(10000)
                    if (inIdx >= 0) {
                        val pts = videoExtractor.sampleTime
                        var size = -1
                        if (pts >= 0 && pts < endUs) {
                            readBuffer.clear()
                            size = videoExtractor.readSampleData(readBuffer, 0)
                        }
                        if (size < 0) {
                            decoder.queueInputBuffer(
                                inIdx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM
                            )
                            decoderEosQueued = true
                        } else {
                            decoder.queueInputBuffer(inIdx, 0, size, pts, 0)
                            videoExtractor.advance()
                        }
                    }
                }

                // Drain the decoder; copy each in-span frame's YUV image
                // into an encoder input buffer with a rebased timestamp.
                val outIdx = decoder.dequeueOutputBuffer(outInfo, 0)
                if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    // ByteBuffer output needs no reconfiguration.
                } else if (outIdx >= 0) {
                    val pts = outInfo.presentationTimeUs
                    if (outInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) {
                        decoderEosSeen = true
                        decoder.releaseOutputBuffer(outIdx, false)
                    } else if (pts >= startUs && pts < endUs && outInfo.size > 0) {
                        val image = decoder.getOutputImage(outIdx)
                        if (image != null) {
                            if (baseUs < 0) baseUs = pts
                            val eIn = encoder.dequeueInputBuffer(10000)
                            if (eIn >= 0) {
                                val encImage = encoder.getInputImage(eIn)
                                if (encImage != null) {
                                    copyYuv(image, encImage, width, height)
                                    encoder.queueInputBuffer(
                                        eIn, 0, width * height * 3 / 2, pts - baseUs, 0
                                    )
                                } else {
                                    encoder.queueInputBuffer(eIn, 0, 0, 0, 0)
                                }
                            }
                            image.close()
                        }
                        decoder.releaseOutputBuffer(outIdx, false)
                    } else {
                        decoder.releaseOutputBuffer(outIdx, false)
                    }
                }
                if (decoderEosSeen && !encoderEosQueued) {
                    val eIn = encoder.dequeueInputBuffer(10000)
                    if (eIn >= 0) {
                        encoder.queueInputBuffer(
                            eIn, 0, 0, lastVideoUs.coerceAtLeast(0),
                            MediaCodec.BUFFER_FLAG_END_OF_STREAM
                        )
                        encoderEosQueued = true
                    }
                }

                // Drain the encoder into the muxer.
                val eIdx = encoder.dequeueOutputBuffer(inInfo, 10000)
                when {
                    eIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        muxVideo = muxer.addTrack(encoder.outputFormat)
                        muxer.start()
                        muxerStarted = true
                    }
                    eIdx >= 0 -> {
                        val buf = encoder.getOutputBuffer(eIdx)!!
                        val isConfig = inInfo.flags and
                            MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0
                        if (!isConfig && inInfo.size > 0 && muxerStarted) {
                            buf.position(inInfo.offset)
                            buf.limit(inInfo.offset + inInfo.size)
                            muxer.writeSampleData(muxVideo, buf, inInfo)
                            videoSamples++
                            lastVideoUs = inInfo.presentationTimeUs
                            onProgress?.invoke(
                                lastVideoUs / 1000L, (endUs - startUs) / 1000L
                            )
                        }
                        encoder.releaseOutputBuffer(eIdx, false)
                        if (inInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) {
                            encoderDone = true
                        }
                    }
                }
            }
            if (videoSamples == 0 || !muxerStarted) {
                throw IOException("no frames in that span")
            }

            // Audio pass: same zero point as the video, copied
            // compressed; samples before it are dropped (at most one
            // AAC frame, about 20ms, of silence at the head).
            if (muxAudio >= 0) {
                val audio = MediaExtractor()
                try {
                    audio.setDataSource(source.absolutePath)
                    audio.selectTrack(audioIndex)
                    audio.seekTo(startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
                    val buffer = ByteBuffer.allocateDirect(512 * 1024)
                    val info = MediaCodec.BufferInfo()
                    while (true) {
                        val pts = audio.sampleTime
                        if (pts < 0 || pts >= endUs) break
                        if (pts >= startUs) {
                            buffer.clear()
                            info.offset = 0
                            info.size = audio.readSampleData(buffer, 0)
                            if (info.size < 0) break
                            info.presentationTimeUs =
                                (pts - baseUs).coerceAtLeast(0)
                            info.flags = 0
                            muxer.writeSampleData(muxAudio, buffer, info)
                            audioSamples++
                        }
                        if (!audio.advance()) break
                    }
                } finally {
                    audio.release()
                }
            }
            muxer.stop()
            stopped = true
        } catch (e: Exception) {
            target.delete()
            throw e
        } finally {
            try { decoder.stop() } catch (_: Exception) { }
            decoder.release()
            videoExtractor.release()
            try { encoder.stop() } catch (_: Exception) { }
            encoder.release()
            try { muxer.release() } catch (_: Exception) { }
        }
        if (!stopped || videoSamples == 0) {
            target.delete()
            throw IOException("could not finalize the trimmed video")
        }
        return Result(
            durationMs = if (lastVideoUs >= 0) lastVideoUs / 1000L else 0L,
            videoSamples = videoSamples,
            audioSamples = audioSamples,
        )
    }

    /** Copies a decoder YUV image into an encoder YUV image, honoring
     *  each plane's row and pixel strides on both sides. */
    private fun copyYuv(src: Image, dst: Image, width: Int, height: Int) {
        for (plane in 0 until 3) {
            val w = if (plane == 0) width else width / 2
            val h = if (plane == 0) height else height / 2
            val sp = src.planes[plane]
            val dp = dst.planes[plane]
            val sBuf = sp.buffer.duplicate()
            val dBuf = dp.buffer.duplicate()
            if (sp.pixelStride == 1 && dp.pixelStride == 1) {
                val row = ByteArray(w)
                for (r in 0 until h) {
                    sBuf.position(r * sp.rowStride)
                    sBuf.get(row, 0, w)
                    dBuf.position(r * dp.rowStride)
                    dBuf.put(row)
                }
            } else {
                for (r in 0 until h) {
                    var sIdx = r * sp.rowStride
                    var dIdx = r * dp.rowStride
                    for (c in 0 until w) {
                        dBuf.put(dIdx, sBuf.get(sIdx))
                        sIdx += sp.pixelStride
                        dIdx += dp.pixelStride
                    }
                }
            }
        }
    }
}
