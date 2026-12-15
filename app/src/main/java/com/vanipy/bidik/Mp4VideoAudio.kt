package com.vanipy.bidik

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer

/**
 * Puts one file's picture together with another file's sound into a new
 * MP4, both copied as compressed samples.
 *
 * Used by every feature that replaces a recording's audio (dubbing, the
 * louder copy). Nothing is decoded here: the video samples move from the
 * original container to the new one unchanged, so rotation, frame
 * timing, quality and size cannot change, and the source file is only
 * ever read.
 */
internal object Mp4VideoAudio {

    data class Result(
        val videoSamples: Int,
        val audioSamples: Int,
        val lastVideoUs: Long
    )

    fun copy(source: File, audioFile: File, target: File): Result {
        val video = videoTrackOf(source)
        val audioIndex: Int
        val audioFormat: MediaFormat
        val audioProbe = MediaExtractor()
        try {
            audioProbe.setDataSource(audioFile.absolutePath)
            var found = -1
            var format: MediaFormat? = null
            for (i in 0 until audioProbe.trackCount) {
                val candidate = audioProbe.getTrackFormat(i)
                val mime = candidate.getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("audio/")) {
                    found = i
                    format = candidate
                    break
                }
            }
            if (found < 0 || format == null) throw IOException("the new audio track is missing")
            audioIndex = found
            audioFormat = format
        } finally {
            audioProbe.release()
        }

        target.parentFile?.mkdirs()
        target.delete()
        val muxer = MediaMuxer(target.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        var videoSamples = 0
        var audioSamples = 0
        var lastVideoUs = 0L
        try {
            val muxVideo = muxer.addTrack(video.format)
            val muxAudio = muxer.addTrack(audioFormat)
            muxer.start()

            val extractor = MediaExtractor()
            try {
                extractor.setDataSource(source.absolutePath)
                extractor.selectTrack(video.index)
                val buffer = ByteBuffer.allocateDirect(4 * 1024 * 1024)
                val info = MediaCodec.BufferInfo()
                while (true) {
                    val pts = extractor.sampleTime
                    if (pts < 0) break
                    buffer.clear()
                    info.offset = 0
                    info.size = extractor.readSampleData(buffer, 0)
                    if (info.size < 0) break
                    info.presentationTimeUs = pts
                    info.flags = if (
                        extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0
                    ) {
                        MediaCodec.BUFFER_FLAG_KEY_FRAME
                    } else {
                        0
                    }
                    muxer.writeSampleData(muxVideo, buffer, info)
                    videoSamples++
                    lastVideoUs = maxOf(lastVideoUs, pts)
                    if (!extractor.advance()) break
                }
            } finally {
                extractor.release()
            }

            val audio = MediaExtractor()
            try {
                audio.setDataSource(audioFile.absolutePath)
                audio.selectTrack(audioIndex)
                val buffer = ByteBuffer.allocateDirect(512 * 1024)
                val info = MediaCodec.BufferInfo()
                while (true) {
                    val pts = audio.sampleTime
                    if (pts < 0) break
                    buffer.clear()
                    info.offset = 0
                    info.size = audio.readSampleData(buffer, 0)
                    if (info.size < 0) break
                    info.presentationTimeUs = pts
                    info.flags = 0
                    muxer.writeSampleData(muxAudio, buffer, info)
                    audioSamples++
                    if (!audio.advance()) break
                }
            } finally {
                audio.release()
            }

            if (videoSamples == 0) throw IOException("no video samples to copy")
            if (audioSamples == 0) throw IOException("no audio samples to copy")
            muxer.stop()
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
        return Result(videoSamples, audioSamples, lastVideoUs)
    }

    private class VideoTrack(val index: Int, val format: MediaFormat)

    private fun videoTrackOf(source: File): VideoTrack {
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(source.absolutePath)
            for (i in 0 until extractor.trackCount) {
                val format = extractor.getTrackFormat(i)
                val mime = format.getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("video/")) return VideoTrack(i, format)
            }
        } finally {
            extractor.release()
        }
        throw IOException("no video track in this recording")
    }
}
