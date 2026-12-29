package com.vanipy.bidik

/**
 * The arithmetic behind the noise clean, kept where a JVM test can prove it.
 *
 * [SoundCleaner] needs a real MediaExtractor, decoder and encoder, so it is measured on a device
 * and only there. The parts of it that are pure arithmetic - what the sound measures, whether it
 * can be cleaned, the sentence the screen shows, and how far into the recording a decoded chunk
 * reaches - are not device code, and leaving them inside the cleaner meant they were only ever
 * proved by a run that takes minutes. They live here instead, where a unit test proves them in
 * seconds, and the cleaner keeps only the codec work.
 */
internal class SoundMeter {
    private var peak = 0.0
    private var sumSquares = 0.0
    private var samples = 0L

    /** Folds one decoded chunk into the running peak and mean. */
    fun add(pcm: ShortArray, frames: Int, channels: Int) {
        val count = frames * channels
        for (i in 0 until count) {
            val value = pcm[i].toDouble() / Short.MAX_VALUE
            val magnitude = kotlin.math.abs(value)
            if (magnitude > peak) peak = magnitude
            sumSquares += value * value
        }
        samples += count.toLong()
    }

    /** What the sound measures, once every chunk has been folded in. */
    fun levels(rate: Int, channels: Int): SoundCleaner.Levels {
        if (samples == 0L) return silentLevels()
        val mean = kotlin.math.sqrt(sumSquares / samples)
        val durationMs = samples * 1000L / (rate.toLong() * channels.toLong())
        return SoundCleaner.Levels(AudioGain.dbOf(peak), AudioGain.dbOf(mean), true, durationMs)
    }
}

/** The measure of a recording with nothing in it, or one that could not be read. */
internal fun silentLevels(): SoundCleaner.Levels =
    SoundCleaner.Levels(Double.NEGATIVE_INFINITY, Double.NEGATIVE_INFINITY, false, 0L)

/**
 * Whether a recording can be cleaned, and why not when it cannot.
 *
 * [levels] is only read when the remover is available, because a copy without the native library
 * refuses before it decodes anything.
 */
internal fun cleanPlan(levels: SoundCleaner.Levels, rnnoiseAvailable: Boolean): SoundCleaner.Plan {
    if (!rnnoiseAvailable) {
        return SoundCleaner.Plan(
            silentLevels(),
            usable = false,
            reason = "the noise remover is not built into this copy of the app"
        )
    }
    if (!levels.hasAudio) {
        return SoundCleaner.Plan(levels, usable = false, reason = "this video has no sound to clean")
    }
    return SoundCleaner.Plan(levels, usable = true, reason = "")
}

/** One line for the screen, in plain words and dB. */
internal fun cleanSummary(beforeDb: Double, afterDb: Double): String {
    val before = if (beforeDb <= Double.NEGATIVE_INFINITY) {
        "silent before"
    } else {
        "peak ${beforeDb.toInt()} dB before"
    }
    return "noise removed ($before, ${afterDb.toInt()} dB after)"
}

/** How far into the recording a decoded chunk reaches, in milliseconds. */
internal fun progressMs(frames: Int, rate: Int): Long =
    if (rate > 0) frames * 1000L / rate else 0L
