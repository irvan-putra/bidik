package com.vanipy.bidik

import android.graphics.Bitmap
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
 * time (slower than the clip's length on a low-end phone) and one
 * generation of quality; [Mp4Trimmer] is the fast, lossless
 * alternative whose start snaps to the nearest earlier keyframe.
 *
 * Frames are decoded through [FrameDecoder], the app-wide single
 * decoder session (phones with hardware codecs break a second
 * concurrent session), one frame per output frame at the capture rate,
 * converted to YUV and fed to a byte-buffer encoder. A MediaCodec
 * decoder pipeline (surface-mode and buffer-mode both) was tried
 * first; the CI emulator's software AVC decoder accepted input but
 * never produced a frame, twice. The primitives used here are the ones
 * the app's tests already prove end to end on the emulator and on the
 * phone. The output is constant-frame-rate at the capture rate.
 *
 * The audio side, when the recording has one, is copied without
 * decoding from the same zero point, so sound and picture stay in
 * sync. The source file is never modified.
 */
object Mp4ExactTrimmer {
    /** The home screen's seam default for the frame-exact export. */
    internal val defaultTrim: (
        File, Long, Long, File, () -> Boolean, ExportProgress, (Int, Int) -> Unit
    ) -> Result =
        { file, startMs, endMs, partial, shouldStop, progress, onFrame ->
            trim(
                file, startMs, endMs, partial,
                shouldStop = shouldStop,
                progress = progress,
                onFrame = onFrame
            )
        }


    /** No frame in or out for this long means the encoder is wedged. */
    private const val STALL_MS = 90_000L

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
        shouldStop: (() -> Boolean)? = null,
        progress: ExportProgress? = null,
        onFrame: ((frame: Int, total: Int) -> Unit)? = null,
    ): Result {
        require(startMs >= 0 && endMs > startMs) { "start/end need end after start" }
        val startUs = startMs * 1000L
        val endUs = endMs * 1000L
        val path = source.absolutePath

        // Track discovery pass: size, mime, and whether an audio track
        // has any sample in the kept range (an empty audio track can
        // make muxer.stop() fail on some devices).
        val probe = MediaExtractor()
        var audioIndex = -1
        var videoFormat: MediaFormat? = null
        var audioFormat: MediaFormat? = null
        var keepAudio = false
        try {
            probe.setDataSource(path)
            var videoIndex = -1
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
            if (videoIndex < 0 || videoFormat == null) {
                throw IOException("no video track in this recording")
            }
            if (audioIndex >= 0 && audioFormat != null) {
                probe.selectTrack(audioIndex)
                probe.seekTo(startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
                while (true) {
                    val pts = probe.sampleTime
                    if (pts < 0 || pts >= endUs) break
                    if (pts >= startUs) { keepAudio = true; break }
                    if (!probe.advance()) break
                }
                probe.unselectTrack(audioIndex)
            }
        } finally {
            probe.release()
        }
        progress?.plan(
            listOfNotNull(
                "re-encoding video frames",
                if (keepAudio) "copying the sound" else null,
                "writing the file"
            )
        )
        progress?.advance()
        val width = videoFormat!!.getInteger(MediaFormat.KEY_WIDTH)
        val height = videoFormat.getInteger(MediaFormat.KEY_HEIGHT)
        val mime = videoFormat.getString(MediaFormat.KEY_MIME)!!
        val fps = CaptureEngine.FRAME_RATE.toLong()
        val frameUs = 1_000_000L / fps
        val spanFrames = ((endUs - startUs) / frameUs).toInt().coerceAtLeast(1)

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

        val muxer = MediaMuxer(target.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        var stopped = false
        var videoSamples = 0
        var audioSamples = 0
        var lastVideoUs = -1L
        try {
            var muxVideo = -1
            val muxAudio = if (keepAudio) muxer.addTrack(audioFormat!!) else -1
            var muxerStarted = false
            val inInfo = MediaCodec.BufferInfo()
            // Hard stall bound: a wedged encoder must fail loudly with
            // the loop state, never hang the caller. It measures time
            // since the last frame went in or came out, not time since
            // the start: a slow phone (about one frame a second on the
            // A24) legitimately runs for minutes, and the old fixed
            // five-minute cap would have aborted a healthy export.
            var lastActivityMs = System.currentTimeMillis()
            val pixels = IntArray(width * height)

            var frame = 0
            var encoderEosQueued = false
            var encoderDone = false
            while (!encoderDone) {
                if (System.currentTimeMillis() - lastActivityMs > STALL_MS) {
                    throw IOException(
                        "exact trim stalled (frame=$frame of $spanFrames, " +
                            "written=$videoSamples eosQueued=$encoderEosQueued)"
                    )
                }
                // Feed one decoded frame per output frame.
                if (!encoderEosQueued && frame < spanFrames) {
                    val eIn = encoder.dequeueInputBuffer(10000)
                    if (eIn >= 0) {
                        val timeUs = startUs + frame * frameUs
                        val bmp = FrameDecoder.frameAt(
                            path, timeUs, width.coerceAtLeast(1),
                            FrameDecoder.PRIORITY_EXPORT
                        )
                        val encImage = encoder.getInputImage(eIn)
                        if (bmp != null && encImage != null) {
                            val scaled = if (bmp.width == width && bmp.height == height) {
                                bmp
                            } else {
                                Bitmap.createScaledBitmap(bmp, width, height, true)
                            }
                            bitmapToYuv(scaled, encImage, width, height, pixels)
                            if (scaled != bmp) scaled.recycle()
                            bmp.recycle()
                            encoder.queueInputBuffer(
                                eIn, 0, width * height * 3 / 2, frame * frameUs, 0
                            )
                        } else {
                            // A frame that will not decode must not kill
                            // the export: write black and keep going.
                            encImage?.let { fillBlack(it, width, height) }
                            encoder.queueInputBuffer(
                                eIn, 0, width * height * 3 / 2, frame * frameUs, 0
                            )
                        }
                        frame++
                        lastActivityMs = System.currentTimeMillis()
                        onFrame?.invoke(frame, spanFrames)
                        if (shouldStop?.invoke() == true) {
                            throw java.util.concurrent.CancellationException("export cancelled")
                        }
                        onProgress?.invoke(
                            frame * 1000L / fps, (endUs - startUs) / 1000L
                        )
                        progress?.frames(frame.toLong(), spanFrames.toLong())
                    }
                } else if (!encoderEosQueued) {
                    val eIn = encoder.dequeueInputBuffer(10000)
                    if (eIn >= 0) {
                        encoder.queueInputBuffer(
                            eIn, 0, 0, frame * frameUs,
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
                        }
                        encoder.releaseOutputBuffer(eIdx, false)
                        lastActivityMs = System.currentTimeMillis()
                        if (inInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) {
                            encoderDone = true
                        }
                    }
                }
            }
            if (videoSamples == 0 || !muxerStarted) {
                throw IOException("no frames in that span")
            }

            // Audio pass: copied compressed from the same zero point;
            // samples before it are dropped (at most one AAC frame,
            // about 20ms, of silence at the head).
            if (muxAudio >= 0) {
                progress?.advance()
                val audio = MediaExtractor()
                try {
                    audio.setDataSource(path)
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
                                (pts - startUs).coerceAtLeast(0)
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
            progress?.advance()
            muxer.stop()
            stopped = true
        } catch (e: Exception) {
            target.delete()
            throw e
        } finally {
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

    /** Converts an ARGB bitmap into the encoder's YUV420 image
     *  (BT.601 video range), honoring plane strides and pixel strides. */
    private fun bitmapToYuv(bmp: Bitmap, dst: Image, width: Int, height: Int, pixels: IntArray) {
        bmp.getPixels(pixels, 0, width, 0, 0, width, height)
        val yPlane = dst.planes[0]
        val uPlane = dst.planes[1]
        val vPlane = dst.planes[2]
        val yBuf = yPlane.buffer.duplicate()
        val uBuf = uPlane.buffer.duplicate()
        val vBuf = vPlane.buffer.duplicate()
        for (r in 0 until height) {
            var idx = r * yPlane.rowStride
            val base = r * width
            for (c in 0 until width) {
                val p = pixels[base + c]
                val red = p shr 16 and 0xFF
                val green = p shr 8 and 0xFF
                val blue = p and 0xFF
                yBuf.put(idx, ((66 * red + 129 * green + 25 * blue + 128) / 256 + 16).toByte())
                idx += yPlane.pixelStride
            }
        }
        for (r in 0 until height / 2) {
            var uIdx = r * uPlane.rowStride
            var vIdx = r * vPlane.rowStride
            for (c in 0 until width / 2) {
                // Average the 2x2 block for the chroma sample.
                var red = 0
                var green = 0
                var blue = 0
                for (dr in 0 until 2) {
                    val base = (2 * r + dr) * width + 2 * c
                    for (dc in 0 until 2) {
                        val p = pixels[base + dc]
                        red += p shr 16 and 0xFF
                        green += p shr 8 and 0xFF
                        blue += p and 0xFF
                    }
                }
                red /= 4
                green /= 4
                blue /= 4
                uBuf.put(uIdx, ((-38 * red - 74 * green + 112 * blue + 128) / 256 + 128).toByte())
                vBuf.put(vIdx, ((112 * red - 94 * green - 18 * blue + 128) / 256 + 128).toByte())
                uIdx += uPlane.pixelStride
                vIdx += vPlane.pixelStride
            }
        }
    }

    /** Fills the encoder image with black (a frame that would not
     *  decode) so the export keeps its timing. */
    private fun fillBlack(dst: Image, width: Int, height: Int) {
        for (plane in 0 until 3) {
            val w = if (plane == 0) width else width / 2
            val h = if (plane == 0) height else height / 2
            val value = if (plane == 0) 16.toByte() else 128.toByte()
            val p = dst.planes[plane]
            val buf = p.buffer.duplicate()
            val row = ByteArray(w) { value }
            if (p.pixelStride == 1) {
                for (r in 0 until h) {
                    buf.position(r * p.rowStride)
                    buf.put(row)
                }
            } else {
                for (r in 0 until h) {
                    var idx = r * p.rowStride
                    for (c in 0 until w) {
                        buf.put(idx, value)
                        idx += p.pixelStride
                    }
                }
            }
        }
    }
}
