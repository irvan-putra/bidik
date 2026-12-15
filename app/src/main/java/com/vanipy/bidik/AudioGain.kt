package com.vanipy.bidik

import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * How much louder a quiet recording can be made without spoiling it.
 *
 * His take from the phone's microphone measured a mean of -28 dB and a
 * peak of -13 dB: quiet, and with plenty of headroom. The rule here is
 * the simple one that cannot distort anything: measure the loudest sample
 * in the track, and raise the whole track so that the loudest sample
 * lands just under full scale. Every sample is scaled by the same
 * amount, so nothing is squashed and nothing clips - the peak defines the
 * ceiling by construction.
 *
 * Two limits keep it honest: a track that is already loud is left alone
 * (gain never goes below 1), and the boost stops at +24 dB, because
 * beyond that the microphone's own hiss would come up with the voice and
 * "louder" would stop meaning "clearer".
 */
object AudioGain {

    /** Where the loudest sample is put, in dBFS. Just under full scale. */
    const val TARGET_PEAK_DB = -1.0

    /** The most this will ever amplify, so noise cannot be blown up. */
    const val MAX_BOOST_DB = 24.0

    fun dbOf(linear: Double): Double =
        if (linear <= 0.0) Double.NEGATIVE_INFINITY else 20.0 * log10(linear)

    fun linearOf(db: Double): Double = 10.0.pow(db / 20.0)

    /**
     * Linear gain for a track whose loudest sample is [peak] (0..1).
     * 1.0 means leave it alone: silence, or a track already at the
     * target.
     */
    fun gainFor(
        peak: Double,
        targetPeakDb: Double = TARGET_PEAK_DB,
        maxBoostDb: Double = MAX_BOOST_DB
    ): Double {
        if (peak <= 0.0 || peak.isNaN()) return 1.0
        val needed = linearOf(targetPeakDb) / peak
        val ceiling = linearOf(maxBoostDb)
        return min(needed, ceiling).coerceAtLeast(1.0)
    }

    /** The peak the track will have after [gain] is applied. */
    fun peakAfter(peak: Double, gain: Double): Double = (peak * gain).coerceAtMost(1.0)

    /**
     * Scales [count] samples in place, clamping anything that would leave
     * the sample range. With a gain from [gainFor] the clamp never
     * fires; it exists so a bug cannot produce a torn waveform.
     * Returns how many samples had to be clamped.
     */
    fun apply(samples: ShortArray, count: Int, gain: Double): Int {
        var clamped = 0
        val limit = count.coerceAtMost(samples.size)
        for (i in 0 until limit) {
            val scaled = (samples[i].toDouble() * gain).roundToInt()
            when {
                scaled > Short.MAX_VALUE -> {
                    samples[i] = Short.MAX_VALUE
                    clamped++
                }
                scaled < Short.MIN_VALUE -> {
                    samples[i] = Short.MIN_VALUE
                    clamped++
                }
                else -> samples[i] = scaled.toShort()
            }
        }
        return clamped
    }

    /** Plain words for what the boost did, for the screen and the log. */
    fun describe(beforeDb: Double, afterDb: Double): String {
        if (beforeDb == Double.NEGATIVE_INFINITY) return "the track was silent, so it was left alone"
        val change = afterDb - beforeDb
        return when {
            change < 0.5 -> "the sound was already loud enough, so it was left alone"
            change < 6.0 -> "the sound was made a little louder"
            change < 14.0 -> "the sound was made clearly louder"
            else -> "the sound was made much louder"
        }
    }
}

/**
 * The loudest and average level of a stretch of PCM, in dBFS.
 *
 * Kept separate from the file work so the measurement itself can be
 * checked with synthetic samples: a known sine's peak, a silent buffer,
 * and the fact that averaging happens over samples and not over chunks.
 */
object PcmLevels {

    /** Peak amplitude of 16-bit PCM, as a 0..1 fraction of full scale. */
    fun peak(samples: ShortArray, count: Int = samples.size): Double {
        var loudest = 0
        for (i in 0 until count.coerceAtMost(samples.size)) {
            val value = abs(samples[i].toInt())
            if (value > loudest) loudest = value
        }
        return loudest.toDouble() / Short.MAX_VALUE
    }

    /** RMS amplitude, as a 0..1 fraction of full scale. */
    fun rms(samples: ShortArray, count: Int = samples.size): Double {
        val limit = count.coerceAtMost(samples.size)
        if (limit <= 0) return 0.0
        var sum = 0.0
        for (i in 0 until limit) {
            val value = samples[i].toDouble() / Short.MAX_VALUE
            sum += value * value
        }
        return kotlin.math.sqrt(sum / limit)
    }

    fun peakDb(samples: ShortArray, count: Int = samples.size): Double =
        AudioGain.dbOf(peak(samples, count))

    fun rmsDb(samples: ShortArray, count: Int = samples.size): Double =
        AudioGain.dbOf(rms(samples, count))
}
