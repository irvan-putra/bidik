package com.vanipy.bidik

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Making a quiet recording louder, measured rather than guessed.
 *
 * His clip from the phone measured a mean of -28 dB with peaks at -13 dB:
 * the shape of a microphone held too far away. The voice is there, just
 * low. This reads the track's real peak, works out the one gain that puts
 * that peak just under full scale, and re-encodes the audio with it. The
 * picture is copied untouched, so nothing about the video changes.
 *
 * What it cannot do, and says so: amplification raises the microphone's
 * own hiss along with the voice. That is why the boost stops at +24 dB
 * and why the screen shows the before and after levels instead of a bare
 * "done".
 */
object AudioLoudness {
    /** The home screen's seam defaults: the plan and the boost, called the way it calls them. */
    internal val defaultPlan: (File) -> Plan = { plan(it) }

    internal val defaultBoost: (File, File, Double, (Long, Long) -> Unit) -> Result =
        { source, target, gain, onProgress -> boost(source, target, gain, onProgress) }


    private const val AAC_MIME = "audio/mp4a-latm"
    private const val AAC_BIT_RATE = 128_000
    private const val CHUNK_FRAMES = 1_024

    /** What the audio track measures now. */
    data class Levels(
        val peakDb: Double,
        val meanDb: Double,
        val hasAudio: Boolean,
        val durationMs: Long
    )

    /** A boost worked out but not applied yet. */
    data class Plan(val levels: Levels, val gain: Double) {
        val gainDb: Double get() = AudioGain.dbOf(gain)
        val afterPeakDb: Double
            get() = AudioGain.dbOf(
                AudioGain.peakAfter(AudioGain.linearOf(levels.peakDb), gain)
            )
        val worthDoing: Boolean get() = gain > 1.0001
    }

    data class Result(
        val beforeDb: Double,
        val afterDb: Double,
        val gainDb: Double,
        val durationMs: Long,
        val audioSamples: Int,
        val videoSamples: Int
    )

    /** Works out the gain for one recording without touching any file. */
    fun plan(file: File): Plan {
        val levels = measure(file)
        return Plan(levels, AudioGain.gainFor(AudioGain.linearOf(levels.peakDb)))
    }

    /** Measures the recording's audio track, decoding it once. */
    fun measure(file: File): Levels = measureWith(file, ::decode)

    /**
     * The same measurement over a decode the caller supplies.
     *
     * A JVM has no AAC decoder, so the samples arrive through this parameter:
     * the peak, the mean, the duration and the two ways a recording can turn
     * out to have no sound at all are arithmetic over those samples, and they
     * are worth proving without a codec.
     */
    internal fun measureWith(
        file: File,
        decodeAudio: (File, (ShortArray, Int, Int, Int) -> Unit) -> Boolean
    ): Levels {
        var peak = 0.0
        var sumSquares = 0.0
        var samples = 0L
        var sampleRate = 0
        var channels = 1
        val found = decodeAudio(file) { pcm, frames, chunkChannels, rate ->
            sampleRate = rate
            channels = chunkChannels
            val count = frames * chunkChannels
            for (i in 0 until count) {
                val value = pcm[i].toDouble() / Short.MAX_VALUE
                val magnitude = kotlin.math.abs(value)
                if (magnitude > peak) peak = magnitude
                sumSquares += value * value
            }
            samples += count.toLong()
        }
        if (!found || samples == 0L) {
            return Levels(Double.NEGATIVE_INFINITY, Double.NEGATIVE_INFINITY, false, 0L)
        }
        val mean = kotlin.math.sqrt(sumSquares / samples)
        val durationMs = samples * 1000L / (sampleRate.toLong() * channels.toLong())
        return Levels(AudioGain.dbOf(peak), AudioGain.dbOf(mean), true, durationMs)
    }

    /**
     * Writes a louder copy of [source] to [target]: the same picture, and
     * the audio decoded, scaled by [gain] and encoded again. The source is
     * only read.
     */
    fun boost(
        source: File,
        target: File,
        gain: Double,
        onProgress: ((doneMs: Long, totalMs: Long) -> Unit)? = null
    ): Result {
        val before = measure(source)
        if (!before.hasAudio) throw IOException("this recording has no sound to raise")
        val temp = File(target.parentFile ?: source.parentFile, target.name + ".audio.mp4")
        try {
            val audioSamples = encodeGained(source, temp, gain, before.durationMs, onProgress)
            val copied = Mp4VideoAudio.copy(source, temp, target)
            return Result(
                beforeDb = before.peakDb,
                afterDb = AudioGain.dbOf(
                    AudioGain.peakAfter(AudioGain.linearOf(before.peakDb), gain)
                ),
                gainDb = AudioGain.dbOf(gain),
                durationMs = copied.lastVideoUs / 1000L,
                audioSamples = audioSamples,
                videoSamples = copied.videoSamples
            )
        } finally {
            temp.delete()
        }
    }

    /** Decodes the whole track with [gain] applied and encodes it to AAC. */
    private fun encodeGained(
        source: File,
        target: File,
        gain: Double,
        durationMs: Long,
        onProgress: ((Long, Long) -> Unit)?
    ): Int {
        target.parentFile?.mkdirs()
        target.delete()
        val muxer = MediaMuxer(target.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        var writer: GainEncoder? = null
        try {
            val ok = decode(source) { pcm, _, channels, rate ->
                val enc = writer ?: GainEncoder(muxer, rate, channels).also { writer = it }
                AudioGain.apply(pcm, pcm.size, gain)
                enc.feed(pcm)
                onProgress?.invoke(enc.positionMs, durationMs)
            }
            if (!ok) throw IOException("this recording's sound could not be read")
            val enc = writer ?: throw IOException("this recording has no sound to raise")
            enc.finish()
            if (enc.samples == 0) throw IOException("the louder audio came out empty")
            muxer.stop()
            return enc.samples
        } catch (e: Exception) {
            target.delete()
            throw e
        } finally {
            writer?.release()
            try {
                muxer.release()
            } catch (_: Exception) {
                // release after a failed stop is best-effort
            }
        }
    }

    /**
     * Feeds PCM into the AAC encoder and writes the encoder's output into
     * the muxer. The muxer starts the moment the encoder publishes its
     * output format, which is what the container needs before any sample
     * can be written.
     */
    private class GainEncoder(
        private val muxer: MediaMuxer,
        private val sampleRate: Int,
        private val channels: Int
    ) {
        private val encoder: MediaCodec = MediaCodec.createEncoderByType(AAC_MIME)
        private val info = MediaCodec.BufferInfo()
        private var track = -1
        private var started = false
        private var frames = 0L

        var samples = 0
            private set

        val positionMs: Long get() = frames * 1000L / sampleRate.coerceAtLeast(1)

        init {
            val format = MediaFormat.createAudioFormat(AAC_MIME, sampleRate, channels).apply {
                setInteger(
                    MediaFormat.KEY_AAC_PROFILE,
                    MediaCodecInfo.CodecProfileLevel.AACObjectLC
                )
                setInteger(MediaFormat.KEY_BIT_RATE, AAC_BIT_RATE)
            }
            encoder.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            encoder.start()
        }

        fun feed(pcm: ShortArray) {
            var offset = 0
            while (offset < pcm.size) {
                val count = minOf(CHUNK_FRAMES * channels, pcm.size - offset)
                var index = encoder.dequeueInputBuffer(10_000L)
                var guard = 0
                while (index < 0 && guard++ < 200) {
                    drain(expectEos = false)
                    index = encoder.dequeueInputBuffer(10_000L)
                }
                if (index < 0) throw IOException("the encoder would not take audio")
                val buffer = encoder.getInputBuffer(index)
                    ?: throw IOException("the encoder lost its input buffer")
                buffer.clear()
                for (i in offset until offset + count) {
                    val value = pcm[i].toInt()
                    buffer.put((value and 0xFF).toByte())
                    buffer.put((value shr 8 and 0xFF).toByte())
                }
                encoder.queueInputBuffer(
                    index, 0, count * 2,
                    frames * 1_000_000L / sampleRate.coerceAtLeast(1), 0
                )
                frames += count / channels
                offset += count
                drain(expectEos = false)
            }
        }

        fun finish() {
            var index = encoder.dequeueInputBuffer(10_000L)
            var guard = 0
            while (index < 0 && guard++ < 200) {
                drain(expectEos = false)
                index = encoder.dequeueInputBuffer(10_000L)
            }
            if (index >= 0) {
                encoder.queueInputBuffer(
                    index, 0, 0,
                    frames * 1_000_000L / sampleRate.coerceAtLeast(1),
                    MediaCodec.BUFFER_FLAG_END_OF_STREAM
                )
            }
            drain(expectEos = true)
        }

        private fun drain(expectEos: Boolean) {
            val deadline = System.nanoTime() + 10_000_000_000L
            while (true) {
                val index = encoder.dequeueOutputBuffer(info, if (expectEos) 10_000L else 0L)
                when {
                    index == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                        if (!expectEos) return
                        if (System.nanoTime() > deadline) {
                            throw IOException("the audio encoder stalled")
                        }
                    }
                    index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        track = muxer.addTrack(encoder.outputFormat)
                        if (!started) {
                            muxer.start()
                            started = true
                        }
                    }
                    index >= 0 -> {
                        val buffer = encoder.getOutputBuffer(index)
                        if (buffer != null && info.size > 0 &&
                            info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0
                        ) {
                            if (started) {
                                muxer.writeSampleData(track, buffer, info)
                                samples++
                            }
                        }
                        encoder.releaseOutputBuffer(index, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
                    }
                }
            }
        }

        fun release() {
            try {
                encoder.stop()
            } catch (_: Exception) {
            }
            try {
                encoder.release()
            } catch (_: Exception) {
            }
        }
    }

    /** Decodes the audio track, handing each PCM chunk to [onChunk]. */
    private fun decode(
        file: File,
        onChunk: (pcm: ShortArray, frames: Int, channels: Int, sampleRate: Int) -> Unit
    ): Boolean {
        val extractor = MediaExtractor()
        var decoder: MediaCodec? = null
        try {
            extractor.setDataSource(file.absolutePath)
            var audioIndex = -1
            var format: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val candidate = extractor.getTrackFormat(i)
                val mime = candidate.getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("audio/")) {
                    audioIndex = i
                    format = candidate
                    break
                }
            }
            if (audioIndex < 0 || format == null) return false
            extractor.selectTrack(audioIndex)
            val mime = format.getString(MediaFormat.KEY_MIME) ?: return false
            val dec = MediaCodec.createDecoderByType(mime)
            decoder = dec
            dec.configure(format, null, null, 0)
            dec.start()
            val info = MediaCodec.BufferInfo()
            var channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceAtLeast(1)
            var sampleRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE).coerceAtLeast(1)
            var inputDone = false
            var outputDone = false
            while (!outputDone) {
                if (!inputDone) {
                    val index = dec.dequeueInputBuffer(10_000L)
                    if (index >= 0) {
                        val buffer = dec.getInputBuffer(index)
                        if (buffer == null) {
                            inputDone = true
                        } else {
                            val size = extractor.readSampleData(buffer, 0)
                            if (size < 0) {
                                dec.queueInputBuffer(
                                    index, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM
                                )
                                inputDone = true
                            } else {
                                dec.queueInputBuffer(index, 0, size, extractor.sampleTime, 0)
                                extractor.advance()
                            }
                        }
                    }
                }
                val outIndex = dec.dequeueOutputBuffer(info, 10_000L)
                when {
                    outIndex == MediaCodec.INFO_TRY_AGAIN_LATER -> Unit
                    outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val out = dec.outputFormat
                        channels = out.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                            .coerceAtLeast(1)
                        sampleRate = out.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                            .coerceAtLeast(1)
                    }
                    outIndex >= 0 -> {
                        val buffer = dec.getOutputBuffer(outIndex)
                        if (buffer != null && info.size > 0) {
                            buffer.position(info.offset)
                            buffer.limit(info.offset + info.size)
                            val shorts = buffer.order(ByteOrder.nativeOrder()).asShortBuffer()
                            val pcm = ShortArray(shorts.remaining())
                            shorts.get(pcm)
                            onChunk(pcm, pcm.size / channels, channels, sampleRate)
                        }
                        dec.releaseOutputBuffer(outIndex, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) {
                            outputDone = true
                        }
                    }
                }
            }
            return true
        } catch (_: Exception) {
            return false
        } finally {
            try {
                decoder?.stop()
            } catch (_: Exception) {
            }
            try {
                decoder?.release()
            } catch (_: Exception) {
            }
            extractor.release()
        }
    }
}
