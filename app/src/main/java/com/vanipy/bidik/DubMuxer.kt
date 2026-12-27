package com.vanipy.bidik

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import java.io.File
import java.io.IOException

/**
 * Builds the dubbed video: the original picture, unchanged, plus the
 * audio recorded during playback as the file's one audio track.
 *
 * Two passes, both container-level except for the audio encode:
 *
 * 1. the spool (microphone PCM already laid out on the video's timeline)
 *    is encoded to AAC into a temporary audio-only MP4, optionally made
 *    louder first with one gain measured from the take's own peak;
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
 * sound, not the room sound plus narration.
 */
object DubMuxer {

    private const val AAC_MIME = "audio/mp4a-latm"
    private const val AAC_BIT_RATE = 128_000
    private const val CHUNK_FRAMES = 1_024
    private const val DRAIN_TIMEOUT_NS = 5_000_000_000L

    data class Result(
        val durationMs: Long,
        val videoSamples: Int,
        val audioSamples: Int,
        val gainDb: Double,
        val beforeDb: Double,
        val afterDb: Double
    ) {
        /** One line for the screen: what the voice measured, before and after. */
        fun levelLine(): String {
            if (gainDb <= 0.5) return AudioGain.describe(beforeDb, afterDb)
            return "voice raised ${gainDb.toInt()} dB (peak ${beforeDb.toInt()} dB to ${afterDb.toInt()} dB)"
        }
    }

    /**
     * The dub screen's seam default: this muxer, called the way the screen calls it.
     *
     * It lives here rather than in DubActivity.kt because the screen's file is measured
     * by JVM tests and this call needs a media codec, so a default sitting there could
     * never be reached on a JVM. This file is measured on a phone.
     */
    internal val defaultDub: (File, DubSpool, File, Boolean, ((Long, Long) -> Unit)?) -> Result =
        { source, spool, target, boost, onProgress ->
            dub(source, spool, target, boost, onProgress)
        }

    /**
     * @param boost raise the take's peak to just under full scale before
     *   encoding, so a quiet recording comes out audible.
     * @param onProgress called with (doneMs, totalMs) while the audio is
     *   encoded, so the screen can say how far along it is.
     */
    internal fun dub(
        source: File,
        spool: DubSpool,
        target: File,
        boost: Boolean = false,
        onProgress: ((doneMs: Long, totalMs: Long) -> Unit)? = null
    ): Result {
        require(spool.frames > 0) { "nothing was recorded to dub with" }
        val peak = if (boost) spoolPeak(spool) else 0.0
        val gain = if (boost) AudioGain.gainFor(peak) else 1.0
        val temp = File(target.parentFile ?: source.parentFile, target.name + ".audio.mp4")
        try {
            val audio = encodeAudio(spool, temp, gain, onProgress)
            val copied = Mp4VideoAudio.copy(source, temp, target)
            return Result(
                durationMs = maxOf(copied.lastVideoUs / 1000L, audio.durationMs),
                videoSamples = copied.videoSamples,
                audioSamples = copied.audioSamples,
                gainDb = AudioGain.dbOf(gain),
                beforeDb = AudioGain.dbOf(peak),
                afterDb = AudioGain.dbOf(AudioGain.peakAfter(peak, gain))
            )
        } finally {
            temp.delete()
        }
    }

    /** The loudest sample in the take, as a 0..1 fraction of full scale. */
    internal fun spoolPeak(spool: DubSpool): Double {
        val pcm = ShortArray(CHUNK_FRAMES * spool.channels)
        var offset = 0L
        var peak = 0.0
        while (offset < spool.lengthBytes) {
            val frames = spool.read(offset, pcm, CHUNK_FRAMES)
            if (frames <= 0) break
            val chunkPeak = PcmLevels.peak(pcm, frames * spool.channels)
            if (chunkPeak > peak) peak = chunkPeak
            offset += frames.toLong() * spool.channels * DubTimeline.BYTES_PER_SAMPLE
        }
        return peak
    }

    private data class Encoded(val durationMs: Long)

    /** Encodes the spool's whole timeline, silence included, to AAC. */
    private fun encodeAudio(
        spool: DubSpool,
        target: File,
        gain: Double,
        onProgress: ((Long, Long) -> Unit)?
    ): Encoded {
        target.parentFile?.mkdirs()
        target.delete()
        val totalBytes = spool.lengthBytes.coerceAtLeast(0L)
        val muxer = MediaMuxer(target.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        var encoder: MediaCodec? = null
        var track = -1
        var started = false
        var samples = 0
        var lastPtsUs = 0L
        var framesDone = 0L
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

            fun drain(expectEos: Boolean) {
                val deadline = System.nanoTime() + DRAIN_TIMEOUT_NS
                while (true) {
                    val index = enc.dequeueOutputBuffer(info, if (expectEos) 10_000L else 0L)
                    when {
                        index == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                            if (!expectEos) return
                            if (System.nanoTime() > deadline) {
                                throw IOException("the audio encoder stalled")
                            }
                        }
                        index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            track = muxer.addTrack(enc.outputFormat)
                            if (!started) {
                                muxer.start()
                                started = true
                            }
                        }
                        index >= 0 -> {
                            val buffer = enc.getOutputBuffer(index)
                            if (buffer != null && info.size > 0 &&
                                info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0
                            ) {
                                if (started) {
                                    muxer.writeSampleData(track, buffer, info)
                                    samples++
                                    lastPtsUs = maxOf(lastPtsUs, info.presentationTimeUs)
                                }
                            }
                            enc.releaseOutputBuffer(index, false)
                            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
                        }
                    }
                }
            }

            fun feed(frames: Int, eosFlag: Boolean) {
                var index = enc.dequeueInputBuffer(10_000L)
                var guard = 0
                while (index < 0 && guard++ < 200) {
                    drain(expectEos = false)
                    index = enc.dequeueInputBuffer(10_000L)
                }
                if (index < 0) throw IOException("the encoder would not take audio")
                val buffer = enc.getInputBuffer(index)
                    ?: throw IOException("the encoder lost its input buffer")
                buffer.clear()
                for (i in 0 until frames * spool.channels) {
                    val value = pcm[i].toInt()
                    buffer.put((value and 0xFF).toByte())
                    buffer.put((value shr 8 and 0xFF).toByte())
                }
                enc.queueInputBuffer(
                    index, 0, frames * spool.channels * DubTimeline.BYTES_PER_SAMPLE,
                    framesDone * 1_000_000L / spool.sampleRate,
                    if (eosFlag) MediaCodec.BUFFER_FLAG_END_OF_STREAM else 0
                )
                framesDone += frames
            }

            while (offsetBytes < totalBytes) {
                val frames = spool.read(offsetBytes, pcm, CHUNK_FRAMES)
                if (frames <= 0) break
                if (gain != 1.0) AudioGain.apply(pcm, frames * spool.channels, gain)
                feed(frames, eosFlag = false)
                drain(expectEos = false)
                offsetBytes += frames.toLong() * spool.channels * DubTimeline.BYTES_PER_SAMPLE
                onProgress?.invoke(
                    DubTimeline.positionMsFor(offsetBytes, spool.sampleRate, spool.channels),
                    DubTimeline.positionMsFor(totalBytes, spool.sampleRate, spool.channels)
                )
            }
            feed(0, eosFlag = true)
            drain(expectEos = true)
            if (!started) throw IOException("the audio track never started")
            if (samples == 0) throw IOException("the dubbed audio came out empty")
            muxer.stop()
            return Encoded(lastPtsUs / 1000L)
        } catch (e: Exception) {
            target.delete()
            throw e
        } finally {
            try {
                encoder?.stop()
            } catch (_: Exception) {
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
}
