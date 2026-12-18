package com.vanipy.bidik

import kotlin.math.log10
import kotlin.math.max

/**
 * What the meter shows, and what it says about the input.
 *
 * The point of the meter is that he sees the microphone is not working
 * before he records, instead of finding out from the file afterwards. That
 * means the words matter as much as the bar: room tone is not silence, and a
 * bar sitting at zero because the room is quiet is not the same as a
 * microphone that is delivering nothing at all.
 *
 * Everything here is plain arithmetic on a peak, so it can be tested without
 * a device.
 */
internal object LevelMeter {

    /** Peak counts at or below this are digital silence, not a quiet room. */
    const val SILENT_PEAK = 3

    /** How long the peak marker stays where the loudest sample put it. */
    const val PEAK_HOLD_MS = 1_500L

    /**
     * CHECKING is not a verdict: the microphone has not answered yet, so the
     * meter must not say "no signal" or anything else about a reading that
     * does not exist. He saw "no signal" beside "checking the microphone...",
     * which is the meter guessing.
     */
    enum class Reading { CHECKING, SILENT, TOO_QUIET, QUIET, GOOD, TOO_LOUD }

    data class State(
        /** Bar fill, 0 to 100, on a decibel scale. */
        val levelPercent: Int,
        /** Where the held peak sits, 0 to 100. */
        val peakPercent: Int,
        val reading: Reading,
        val label: String,
        /** The peak this state was built from, in raw counts. */
        val peak: Int
    )

    /** Decibels below full scale for a peak in raw counts. */
    fun db(peak: Int): Double =
        if (peak <= 0) -120.0 else 20.0 * log10(peak.toDouble() / 32767.0)

    /** 0 to 100 across the range a voice can plausibly occupy. */
    fun percentFor(peak: Int): Int {
        if (peak <= 0) return 0
        val db = db(peak)
        val scaled = ((db + 60.0) / 60.0) * 100.0
        return scaled.toInt().coerceIn(0, 100)
    }

    fun readingFor(peak: Int): Reading {
        if (peak <= SILENT_PEAK) return Reading.SILENT
        val db = db(peak)
        return when {
            db < -45.0 -> Reading.TOO_QUIET
            db < -30.0 -> Reading.QUIET
            db <= -6.0 -> Reading.GOOD
            else -> Reading.TOO_LOUD
        }
    }

    /**
     * The words under the bar. A quiet room says so; only a microphone
     * delivering nothing says nothing.
     */
    fun labelFor(reading: Reading): String = when (reading) {
        Reading.CHECKING -> ""
        Reading.SILENT -> "no signal"
        Reading.TOO_QUIET -> "too quiet - speak up or move closer"
        Reading.QUIET -> "quiet but usable"
        Reading.GOOD -> "good"
        Reading.TOO_LOUD -> "too loud - move back"
    }

    /**
     * Before there is any reading: an empty bar and no words at all. The
     * screen says it is still checking underneath, in its own line.
     */
    fun checking(): State = State(
        levelPercent = 0,
        peakPercent = 0,
        reading = Reading.CHECKING,
        label = "",
        peak = 0
    )

    /**
     * A state from the latest peak and the held one. [sinceHeldMs] is how long
     * ago the held peak was last beaten, so the marker can fall back after
     * [PEAK_HOLD_MS].
     */
    fun state(peak: Int, heldPeak: Int, sinceHeldMs: Long): State {
        val held = if (sinceHeldMs <= PEAK_HOLD_MS) max(heldPeak, peak) else peak
        val reading = readingFor(peak)
        return State(
            levelPercent = percentFor(peak),
            peakPercent = percentFor(held),
            reading = reading,
            label = labelFor(reading),
            peak = peak
        )
    }

    /**
     * The sentence for a whole check: what the meter saw at its loudest while
     * he was asked to speak, against the quiet room before it.
     */
    fun summary(roomPeak: Int, speechPeak: Int): String = when {
        speechPeak <= SILENT_PEAK -> "the microphone is delivering nothing"
        speechPeak <= roomPeak + 1 -> "the microphone hears the room but not a voice"
        readingFor(speechPeak) == Reading.TOO_QUIET ->
            "the microphone hears you, but too quietly to use"
        readingFor(speechPeak) == Reading.TOO_LOUD -> "the microphone hears you, and too loudly"
        else -> "the microphone hears you"
    }
}
