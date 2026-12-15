package com.vanipy.bidik

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer

/**
 * Builds the dubbed video: the original picture, unchanged, plus the
 * audio recorded during playback as the file's one audio track.
 *
 * Two passes, both container-level except for the audio encode:
 *
 * 1. the spool (microphone PCM already laid out on the video's timeline)
 *    is encoded to AAC into a temporary audio-only MP4;
 * 2. the video samples are copied out of the original file and the audio
 *    samples out of the temporary one, into the new file.
 *
 * The picture is copied, never re-encoded, so a dub cannot change the
 * video's quality, its rotation, its frame timings or its size. The
 * source file is only ever read.
 *
 * The new audio replaces the old track rather than mixing with it. His
 * reason for wanting this feature was that the phone's microphone is
 * poor at a distance: he wants his close narration in place of the room
 * sound, not the room sound plus narration. (Mixing stays open; it needs
 * the original track decoded and resampled first.)
 */
object DubMuxer {

    private const val AAC_MIME = "audio/mp4a-latm"
    private const val AAC_BIT_RATE = 128_000
    private const val CHUNK_FRAMES = 1024
    private const val DRAIN_TIMEOUT_NS = 5_000_000_000L

    data class Result(
        val durationMs: Long,
        val videoSamples: Int,
        val audioSamples: Int,
        val audioBytes: Long
    )

    /**
     * @param onProgress called with (doneMs, totalMs) while the audio is
     *   encoded, so the screen can say how far along it is.
     */
    internal fun dub(
        source: File,
        spool: DubSpool,
        target: File,
        onProgress: ((doneMs: Long, totalMs: Long) -> Unit)? = null
    ): Result {
        require(spool.frames > 0) { "nothing was recorded to dub with" }
        val video = probeVideo(source)
        val temp = File(target.parentFile ?: source.parentFile, target.name + ".audio.mp4")
        try {
            val audio = encodeAudio(spool, temp, onProgress)
            val result = copyTracks(source, temp, video, target)
            return result.copy(
                durationMs = maxOf(result.durationMs, audio.durationMs),
                audioBytes = temp.length()
            )
        } finally {
            temp.delete()
        }
    }

    private data class VideoTrack(val index: Int, val format: MediaFormat)

    private fun probeVideo(source: File): VideoTrack {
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

    /** Encodes the spool's whole timeline, silence included, to AAC. */
    private fun encodeAudio(
        spool: DubSpool,
        target: File,
        onProgress: ((Long, Long) -> Unit)?
    ): Result {
        target.parentFile?.mkdirs()
        target.delete()
        val totalBytes = spool.lengthBytes.coerceAtLeast(0L)
        val muxer = MediaMuxer(target.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        var encoder: MediaCodec? = null
        var track = -1
        var started = false
        var samples = 0
        var lastPtsUs = 0L
        try {
            val format = MediaFormat.createAudioFormat(
                AAC_MIME, spool.sampleRate, spool.channels
            ).apply {
                setInteger(
                    MediaFormat.KEY_AAC_PROFILE,
                    MediaCodecInfo.CodecProfileLevel.AACObjectLC
                )
                setInteger(MediaFormat.KEY_BIT_RATE, AAC_BIT_RATE)
            }
            val enc = MediaCodec.createEncoderByType(AAC_MIME)
            enc.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            enc.start()
            encoder = enc
            val info = MediaCodec.BufferInfo()
            val pcm = ShortArray(CHUNK_FRAMES * spool.channels)
            var offsetBytes = 0L
            var framesDone = 0L
            var eos = false

            fun drain(expectEos: Boolean): Boolean {
                val deadline = System.nanoTime() + DRAIN_TIMEOUT_NS
                while (true) {
                    val index = enc.dequeueOutputBuffer(info, if (expectEos) 10_000L else 0L)
                    when {
                        index == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                            if (!expectEos) return true
                            if (System.nanoTime() > deadline) {
                                throw IOException("the audio encoder stalled")
                            }
                        }
                        index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            track = muxer.addTrack(enc.outputFormat)
                            muxer.start()
                            started = true
                        }
                        index >= 0 -> {
                            val buffer: ByteBuffer? = enc.getOutputBuffer(index)
                            if (buffer != null && info.size > 0 &&
                                info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0
                            ) {
                                if (!started) {
                                    throw IOException("audio samples before the muxer started")
                                }
                                muxer.writeSampleData(track, buffer, info)
                                samples++
                                lastPtsUs = maxOf(lastPtsUs, info.presentationTimeUs)
                            }
                            enc.releaseOutputBuffer(index, false)
                            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) {
                                return true
                            }
                        }
                    }
                }
            }

            fun feed(frames: Int, eosFlag: Boolean): Boolean {
                val index = enc.dequeueInputBuffer(10_000L)
                if (index < 0) return false
                val buffer = enc.getInputBuffer(index) ?: return false
                buffer.clear()
                val bytes = frames * spool.channels * DubTimeline.BYTES_PER_SAMPLE
                for (s in 0 until frames * spool.channels) {
                    buffer.put((pcm[s].toInt() and 0xFF).toByte())
                    buffer.put((pcm[s].toInt() shr 8 and 0xFF).toByte())
                }
                val ptsUs = framesDone * 1_000_000L / spool.sampleRate
                enc.queueInputBuffer(
                    index, 0, bytes, ptsUs,
                    if (eosFlag) MediaCodec.BUFFER_FLAG_END_OF_STREAM else 0
                )
                framesDone += frames
                return true
            }

            // Feed the whole timeline; the encoder publishes its output
            // format on its first output buffer, which is what the muxer
            // needs before it can start.
            while (offsetBytes < totalBytes) {
                val frames = spool.read(offsetBytes, pcm, CHUNK_FRAMES)
                if (frames <= 0) break
                var fed = false
                while (!fed) {
                    fed = feed(frames, eosFlag = false)
                    drain(expectEos = false)
                }
                offsetBytes += frames.toLong() * spool.channels * DubTimeline.BYTES_PER_SAMPLE
                onProgress?.invoke(
                    DubTimeline.positionMsFor(offsetBytes, spool.sampleRate, spool.channels),
                    DubTimeline.positionMsFor(totalBytes, spool.sampleRate, spool.channels)
                )
            }
            var sentEos = false
            while (!sentEos) {
                sentEos = feed(0, eosFlag = true)
                drain(expectEos = false)
            }
            drain(expectEos = true)
            if (!started) throw IOException("the audio track never started")
            muxer.stop()
            if (samples == 0) throw IOException("the dubbed audio came out empty")
            return Result(
                durationMs = lastPtsUs / 1000L,
                videoSamples = 0,
                audioSamples = samples,
                audioBytes = target.length()
            )
        } catch (e: Exception) {
            target.delete()
            throw e
        } finally {
            try {
                encoder?.stop()
            } catch (_: Exception) {
                // a failed encode is reported by the throw above
            }
            try {
                encoder?.release()
            } catch (_: Exception) {
            }
            try {
                muxer.release()
            } catch (_: Exception) {
            }
        }
    }

    /** Copies the picture from [source] and the audio from [audio] into [target]. */
    private fun copyTracks(
        source: File,
        audio: File,
        video: VideoTrack,
        target: File
    ): Result {
        val audioExtractor = MediaExtractor()
        var audioIndex = -1
        var audioFormat: MediaFormat? = null
        try {
            audioExtractor.setDataSource(audio.absolutePath)
            for (i in 0 until audioExtractor.trackCount) {
                val format = audioExtractor.getTrackFormat(i)
                val mime = format.getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("audio/")) {
                    audioIndex = i
                    audioFormat = format
                    break
                }
            }
        } finally {
            audioExtractor.release()
        }
        if (audioIndex < 0 || audioFormat == null) {
            throw IOException("the dubbed audio track is missing")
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

            val audioSource = MediaExtractor()
            try {
                audioSource.setDataSource(audio.absolutePath)
                audioSource.selectTrack(audioIndex)
                val buffer = ByteBuffer.allocateDirect(512 * 1024)
                val info = MediaCodec.BufferInfo()
                while (true) {
                    val pts = audioSource.sampleTime
                    if (pts < 0) break
                    buffer.clear()
                    info.offset = 0
                    info.size = audioSource.readSampleData(buffer, 0)
                    if (info.size < 0) break
                    info.presentationTimeUs = pts
                    info.flags = 0
                    muxer.writeSampleData(muxAudio, buffer, info)
                    audioSamples++
                    if (!audioSource.advance()) break
                }
            } finally {
                audioSource.release()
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
        return Result(
            durationMs = lastVideoUs / 1000L,
            videoSamples = videoSamples,
            audioSamples = audioSamples,
            audioBytes = 0L
        )
    }
}
