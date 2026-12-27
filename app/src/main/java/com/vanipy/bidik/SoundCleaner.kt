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
 * Removing background noise from a saved recording with rnnoise.
 *
 * The picture is copied untouched; only the sound is decoded, turned into
 * the shape rnnoise wants (48 kHz mono, 480 samples at a time), cleaned,
 * and encoded again. The original file is only read, and the result is a
 * new file beside it.
 *
 * The output is 48 kHz mono rather than the source's rate and channel
 * count. That is deliberate: resampling the cleaned audio back down
 * would add a second resampler for no audible gain on a phone recording,
 * and every player handles a 48 kHz mono track.
 */
object SoundCleaner {
    /** The home screen's seam default for the noise clean. */
    internal val defaultClean: (File, File, (Long, Long) -> Unit) -> Result =
        { source, target, onProgress -> clean(source, target, onProgress) }


    private const val AAC_MIME = "audio/mp4a-latm"
    private const val AAC_BIT_RATE = 128_000

    /** What the sound measures now. */
    data class Levels(
        val peakDb: Double,
        val meanDb: Double,
        val hasAudio: Boolean,
        val durationMs: Long
    )

    data class Plan(val levels: Levels, val usable: Boolean, val reason: String)

    data class Result(
        val beforeDb: Double,
        val afterDb: Double,
        val durationMs: Long,
        val audioSamples: Int,
        val videoSamples: Int,
        val framesProcessed: Int,
        val framesWithVoice: Int
    ) {
        /** One line for the screen, in plain words and dB. */
        fun summary(): String {
            val before = if (beforeDb <= Double.NEGATIVE_INFINITY) {
                "silent before"
            } else {
                "peak ${beforeDb.toInt()} dB before"
            }
            return "noise removed ($before, ${afterDb.toInt()} dB after)"
        }
    }

    /** Works out whether this file can be cleaned, without writing anything. */
    fun plan(file: File): Plan {
        if (!Rnnoise.available) {
            return Plan(
                Levels(Double.NEGATIVE_INFINITY, Double.NEGATIVE_INFINITY, false, 0L),
                usable = false,
                reason = "the noise remover is not built into this copy of the app"
            )
        }
        val levels = measure(file)
        if (!levels.hasAudio) {
            return Plan(levels, usable = false, reason = "this video has no sound to clean")
        }
        return Plan(levels, usable = true, reason = "")
    }

    /** Measures the recording's audio track, decoding it once. */
    fun measure(file: File): Levels {
        var peak = 0.0
        var sumSquares = 0.0
        var samples = 0L
        var rate = 0
        var channels = 1
        val found = decode(file) { pcm, frames, chunkChannels, chunkRate ->
            rate = chunkRate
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
        val durationMs = samples * 1000L / (rate.toLong() * channels.toLong())
        return Levels(AudioGain.dbOf(peak), AudioGain.dbOf(mean), true, durationMs)
    }

    /**
     * Writes a cleaned copy of [source] to [target]. Throws when the sound
     * cannot be read or rnnoise cannot run.
     */
    fun clean(
        source: File,
        target: File,
        onProgress: ((doneMs: Long, totalMs: Long) -> Unit)? = null
    ): Result {
        if (!Rnnoise.available) throw IOException("the noise remover is not available")
        val before = measure(source)
        if (!before.hasAudio) throw IOException("this recording has no sound to clean")
        val temp = File(target.parentFile ?: source.parentFile, target.name + ".audio.mp4")
        try {
            val cleaned = cleanAudio(source, temp, before.durationMs, onProgress)
            val copied = Mp4VideoAudio.copy(source, temp, target)
            return Result(
                beforeDb = before.peakDb,
                afterDb = cleaned.afterPeakDb,
                durationMs = copied.lastVideoUs / 1000L,
                audioSamples = copied.audioSamples,
                videoSamples = copied.videoSamples,
                framesProcessed = cleaned.framesProcessed,
                framesWithVoice = cleaned.framesWithVoice
            )
        } finally {
            temp.delete()
        }
    }

    private data class Cleaned(
        val afterPeakDb: Double,
        val framesProcessed: Int,
        val framesWithVoice: Int
    )

    private fun cleanAudio(
        source: File,
        target: File,
        durationMs: Long,
        onProgress: ((Long, Long) -> Unit)?
    ): Cleaned {
        target.parentFile?.mkdirs()
        target.delete()
        val muxer = MediaMuxer(target.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        var writer: AacWriter? = null
        var handle = 0L
        var framesProcessed = 0
        var framesWithVoice = 0
        var afterPeak = 0.0
        val frame = ShortArray(Rnnoise.FRAME)
        var filled = 0
        val resampler = LinearResampler(Rnnoise.SAMPLE_RATE)
        val mono = ArrayList<Float>(4_096)
        try {
            val ok = decode(source) { pcm, frames, channels, rate ->
                resampler.setInputRate(rate)
                mono.clear()
                resampler.feed(pcm, frames, channels, mono)
                for (value in mono) {
                    val scaled = (value * Short.MAX_VALUE)
                        .coerceIn(Short.MIN_VALUE.toFloat(), Short.MAX_VALUE.toFloat())
                    frame[filled++] = scaled.toInt().toShort()
                    if (filled == Rnnoise.FRAME) {
                        if (handle == 0L) handle = Rnnoise.create()
                        val voice = Rnnoise.process(handle, frame)
                        framesProcessed++
                        if (voice > 0) framesWithVoice++
                        for (sample in frame) {
                            val magnitude = kotlin.math.abs(sample.toDouble() / Short.MAX_VALUE)
                            if (magnitude > afterPeak) afterPeak = magnitude
                        }
                        val w = writer ?: AacWriter(muxer, Rnnoise.SAMPLE_RATE, 1)
                            .also { writer = it }
                        w.feed(frame)
                        filled = 0
                    }
                }
                onProgress?.invoke(
                    if (rate > 0) frames * 1000L / rate else 0L,
                    durationMs
                )
            }
            if (!ok) throw IOException("this recording's sound could not be read")
            // A last, partly filled frame is padded with silence so the
            // tail of the last word is not cut off.
            if (filled > 0) {
                for (i in filled until Rnnoise.FRAME) frame[i] = 0
                if (handle == 0L) handle = Rnnoise.create()
                Rnnoise.process(handle, frame)
                framesProcessed++
                val w = writer ?: AacWriter(muxer, Rnnoise.SAMPLE_RATE, 1)
                    .also { writer = it }
                w.feed(frame)
            }
            val w = writer ?: throw IOException("this recording has no sound to clean")
            w.finish()
            if (w.samples == 0) throw IOException("the cleaned audio came out empty")
            muxer.stop()
            return Cleaned(
                afterPeakDb = AudioGain.dbOf(afterPeak),
                framesProcessed = framesProcessed,
                framesWithVoice = framesWithVoice
            )
        } catch (e: Exception) {
            target.delete()
            throw e
        } finally {
            if (handle != 0L) Rnnoise.destroy(handle)
            writer?.release()
            try {
                muxer.release()
            } catch (_: Exception) {
            }
        }
    }

    /**
     * Streams PCM into the AAC encoder and writes the encoder's output
     * into the muxer, which starts as soon as the encoder publishes its
     * format.
     */
    private class AacWriter(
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
                val count = minOf(1_024 * channels, pcm.size - offset)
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
                            info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0 &&
                            started
                        ) {
                            muxer.writeSampleData(track, buffer, info)
                            samples++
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
            var rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE).coerceAtLeast(1)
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
                        rate = out.getInteger(MediaFormat.KEY_SAMPLE_RATE).coerceAtLeast(1)
                    }
                    outIndex >= 0 -> {
                        val buffer = dec.getOutputBuffer(outIndex)
                        if (buffer != null && info.size > 0) {
                            buffer.position(info.offset)
                            buffer.limit(info.offset + info.size)
                            val shorts = buffer.order(ByteOrder.nativeOrder()).asShortBuffer()
                            val pcm = ShortArray(shorts.remaining())
                            shorts.get(pcm)
                            onChunk(pcm, pcm.size / channels, channels, rate)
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

/**
 * A streaming resampler that turns any rate into rnnoise's 48 kHz mono.
 *
 * Linear interpolation between the two nearest input samples: a cheap
 * resampler, which for a phone recording cleaned for speech is enough.
 *
 * Kept as plain arithmetic so the length and the shape of the output can
 * be checked on a machine with no audio hardware.
 */
internal class LinearResampler(private val outputRate: Int) {

    private var inputRate = outputRate
    private var pending = FloatArray(0)
    private var position = 0.0

    fun setInputRate(rate: Int) {
        if (rate <= 0 || rate == inputRate) return
        inputRate = rate
        pending = FloatArray(0)
        position = 0.0
    }

    /** Mixes [frames] interleaved samples down to mono and resamples them. */
    fun feed(pcm: ShortArray, frames: Int, channels: Int, out: MutableList<Float>) {
        if (frames <= 0) return
        val buffer = FloatArray(pending.size + frames)
        pending.copyInto(buffer)
        for (i in 0 until frames) {
            var sum = 0f
            for (c in 0 until channels) {
                sum += pcm[i * channels + c].toFloat() / Short.MAX_VALUE
            }
            buffer[pending.size + i] = sum / channels
        }
        if (inputRate == outputRate) {
            for (i in 0 until frames) out.add(buffer[pending.size + i])
            pending = FloatArray(0)
            position = 0.0
            return
        }
        val step = inputRate.toDouble() / outputRate
        var i = position
        while (true) {
            val index = i.toInt()
            if (index + 1 >= buffer.size) break
            val frac = (i - index).toFloat()
            out.add(buffer[index] * (1f - frac) + buffer[index + 1] * frac)
            i += step
        }
        val consumed = i.toInt().coerceIn(0, buffer.size)
        pending = buffer.copyOfRange(consumed, buffer.size)
        position = i - consumed
    }
}
