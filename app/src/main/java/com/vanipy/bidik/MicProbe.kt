package com.vanipy.bidik

import android.media.MediaRecorder

/**
 * Checks that the microphone actually delivers a signal before a clip is
 * recorded.
 *
 * 0.1.19 wrote a real AAC track that was digital silence (mean -71 dB): the
 * encoder was configured and fed, the input was empty. Measuring each
 * candidate source for a fraction of a second before recording tells the
 * difference between a source the phone refuses to feed and a source that
 * works, and it can pick the other one instead of shipping a silent clip.
 */
object MicProbe {

    /** Peak of a live microphone is thousands; digital silence is a few
     *  tens of counts of dither, so this splits them with room to spare. */
    const val SILENT_PEAK = 200

    const val SAMPLE_RATE = 16000

    /** Peak absolute sample of 16-bit mono samples. */
    fun peakOf(samples: ShortArray, count: Int = samples.size): Int {
        var peak = 0
        for (i in 0 until count.coerceAtMost(samples.size)) {
            val value = if (samples[i] < 0) -samples[i].toInt() else samples[i].toInt()
            if (value > peak) peak = value
        }
        return peak
    }

    /**
     * Which source to record with, from what each one measured. MIC first,
     * CAMCORDER only when MIC measured silence and CAMCORDER did not, and
     * MIC when both are silent so the clip keeps a track to inspect.
     */
    fun chooseSource(micPeak: Int, camcorderPeak: Int): Int = when {
        micPeak >= SILENT_PEAK -> MediaRecorder.AudioSource.MIC
        camcorderPeak >= SILENT_PEAK -> MediaRecorder.AudioSource.CAMCORDER
        else -> MediaRecorder.AudioSource.MIC
    }

    /** Whether a measured peak counts as real signal. */
    fun hasSignal(peak: Int): Boolean = peak >= SILENT_PEAK

    /** The other of the two sources a dub can record from. */
    fun otherSource(source: Int): Int =
        if (source == MediaRecorder.AudioSource.CAMCORDER) {
            MediaRecorder.AudioSource.MIC
        } else {
            MediaRecorder.AudioSource.CAMCORDER
        }

    /**
     * The source a take should move to, given what the other one measured, or
     * null to stay. A take only moves to a source that actually answered:
     * moving from one silent source to another only costs the take more time.
     */
    fun switchTarget(from: Int, measured: Int): Int? =
        if (hasSignal(measured)) otherSource(from) else null

    /** The plain verdict the microphone test shows. */
    fun verdictFor(peak: Int): String =
        if (hasSignal(peak)) "hearing you" else "hearing nothing"

    /** Meter fill 0..100 from a peak, on a decibel scale so a quiet room
     *  sits low and speech fills the bar. */
    fun meterPercent(peak: Int): Int {
        if (peak <= 0) return 0
        val db = 20.0 * kotlin.math.log10(peak.toDouble() / 32767.0)
        return (((db + 60.0) / 60.0) * 100.0).toInt().coerceIn(0, 100)
    }

    /**
     * Peak level a source delivers over [millis], or -1 when it cannot be
     * opened at all. Released before returning, so the recorder that
     * follows is not competing for the microphone.
     */
    @Suppress("DEPRECATION")
    fun measure(source: Int, millis: Int = 200, sampleRate: Int = SAMPLE_RATE): Int =
        stream(source, millis, sampleRate) { }

    /**
     * Reads [source] for [millis], reporting the peak of every chunk to
     * [onLevel] as it arrives (the live meter), and returning the overall
     * peak, or -1 when the source cannot be opened. Nothing is written to
     * disk and nothing leaves the phone.
     */
    @Suppress("DEPRECATION")
    fun stream(
        source: Int,
        millis: Int,
        sampleRate: Int = SAMPLE_RATE,
        onLevel: (Int) -> Unit
    ): Int = MicCapture.measurePeak(source, millis, sampleRate, onLevel = onLevel)
}
