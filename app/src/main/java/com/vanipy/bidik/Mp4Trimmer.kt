package com.vanipy.bidik

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer

/**
 * Cuts a span out of a recording without re-encoding: compressed
 * samples are copied container-to-container, so the result keeps the
 * original quality and the cut is fast even on a low-end phone.
 *
 * The video side must start on a keyframe, so the actual start lands
 * on the nearest keyframe at or before the requested start (bidik
 * recordings carry one keyframe per second), and [Result.actualStartMs]
 * says where it really landed. The audio side, when the recording has
 * one, starts at that same zero point so sound and picture stay in
 * sync; audio samples before it are dropped.
 *
 * The source file is never modified.
 */
object Mp4Trimmer {
    /** The home screen's seam default for the copy-cut export. */
    internal val defaultTrim: (File, Long, Long, File, () -> Boolean, ExportProgress) -> Result =
        { file, startMs, endMs, partial, shouldStop, progress ->
            trim(file, startMs, endMs, partial, shouldStop = shouldStop, progress = progress)
        }


    /**
     * Sync-sample (keyframe) times of the video track, in ms. Reads the
     * container index only - no decoder is touched, so this is safe to
     * run any time, even beside an active decode. Drawn as tick marks on
     * the trim timeline so a copy-cut's possible start points are
     * visible while dragging.
     */
    fun syncPointsMs(source: File): LongArray {
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(source.absolutePath)
            var videoIndex = -1
            for (i in 0 until extractor.trackCount) {
                val mime = extractor.getTrackFormat(i).getString(MediaFormat.KEY_MIME)
                if (mime != null && mime.startsWith("video/")) {
                    videoIndex = i
                    break
                }
            }
            if (videoIndex < 0) return LongArray(0)
            extractor.selectTrack(videoIndex)
            extractor.seekTo(0, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            val out = ArrayList<Long>()
            while (true) {
                val pts = extractor.sampleTime
                if (pts < 0) break
                if (extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) {
                    out.add(pts / 1000L)
                }
                if (!extractor.advance()) break
            }
            return out.toLongArray()
        } catch (e: Exception) {
            return LongArray(0)
        } finally {
            extractor.release()
        }
    }

    data class Result(
        /** Where the video really starts (keyframe), ms in source time. */
        val actualStartMs: Long,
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
    ): Result {
        require(startMs >= 0 && endMs > startMs) { "start/end need end after start" }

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
        val startUs = startMs * 1000L
        val endUs = endMs * 1000L

        // The video zero point is the nearest keyframe at or before the
        // requested start; find it before starting the muxer so the
        // audio probe below uses the same zero.
        val offsetUs = run {
            val video = MediaExtractor()
            try {
                video.setDataSource(source.absolutePath)
                video.selectTrack(videoIndex)
                video.seekTo(startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
                val pts = video.sampleTime
                if (pts < 0 || pts >= endUs) {
                    throw IOException("no frames in that span")
                }
                pts
            } finally {
                video.release()
            }
        }

        // Add the audio track only when at least one audio sample lands
        // inside the kept range: an empty track can make muxer.stop()
        // fail on some devices.
        val keepAudio = audioIndex >= 0 && audioFormat != null && run {
            val audio = MediaExtractor()
            try {
                audio.setDataSource(source.absolutePath)
                audio.selectTrack(audioIndex)
                audio.seekTo(offsetUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
                var found = false
                while (true) {
                    val pts = audio.sampleTime
                    if (pts < 0 || pts >= endUs) break
                    if (pts >= offsetUs) { found = true; break }
                    if (!audio.advance()) break
                }
                found
            } finally {
                audio.release()
            }
        }

        target.parentFile?.mkdirs()
        target.delete()
        val muxer = MediaMuxer(target.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        var videoSamples = 0
        var audioSamples = 0
        var lastVideoUs = 0L
        var stopped = false
        try {
            val muxVideo = muxer.addTrack(videoFormat)
            val muxAudio = if (keepAudio) muxer.addTrack(audioFormat!!) else -1
            muxer.start()

            // Video pass.
            val video = MediaExtractor()
            try {
                video.setDataSource(source.absolutePath)
                video.selectTrack(videoIndex)
                video.seekTo(offsetUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
                val buffer = ByteBuffer.allocateDirect(4 * 1024 * 1024)
                val info = MediaCodec.BufferInfo()
                while (true) {
                    val pts = video.sampleTime
                    if (pts < 0 || pts >= endUs) break
                    buffer.clear()
                    info.offset = 0
                    info.size = video.readSampleData(buffer, 0)
                    if (info.size < 0) break
                    info.presentationTimeUs = pts - offsetUs
                    info.flags = if (video.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) {
                        MediaCodec.BUFFER_FLAG_KEY_FRAME
                    } else {
                        0
                    }
                    muxer.writeSampleData(muxVideo, buffer, info)
                    videoSamples++
                    lastVideoUs = pts - offsetUs
                    if (shouldStop?.invoke() == true) {
                        throw java.util.concurrent.CancellationException("export cancelled")
                    }
                    onProgress?.invoke(lastVideoUs / 1000L, (endUs - offsetUs) / 1000L)
                    progress?.frames(
                        lastVideoUs * CaptureEngine.FRAME_RATE / 1_000_000L,
                        ((endUs - offsetUs) * CaptureEngine.FRAME_RATE / 1_000_000L).coerceAtLeast(1)
                    )
                    if (!video.advance()) break
                }
            } finally {
                video.release()
            }
            if (videoSamples == 0) {
                throw IOException("no frames in that span")
            }

            // Audio pass: same zero point as the video, so the two stay
            // in sync; samples before it are dropped.
            if (muxAudio >= 0) {
                val audio = MediaExtractor()
                try {
                    audio.setDataSource(source.absolutePath)
                    audio.selectTrack(audioIndex)
                    audio.seekTo(offsetUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
                    val buffer = ByteBuffer.allocateDirect(512 * 1024)
                    val info = MediaCodec.BufferInfo()
                    while (true) {
                        val pts = audio.sampleTime
                        if (pts < 0 || pts >= endUs) break
                        if (pts >= offsetUs) {
                            buffer.clear()
                            info.offset = 0
                            info.size = audio.readSampleData(buffer, 0)
                            if (info.size < 0) break
                            info.presentationTimeUs = pts - offsetUs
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
            try {
                muxer.release()
            } catch (_: Exception) {
                // release after a failed stop is best-effort
            }
        }
        if (!stopped || videoSamples == 0) {
            target.delete()
            throw IOException("could not finalize the trimmed video")
        }
        return Result(
            actualStartMs = offsetUs / 1000L,
            durationMs = lastVideoUs / 1000L,
            videoSamples = videoSamples,
            audioSamples = audioSamples,
        )
    }
}
