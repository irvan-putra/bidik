package com.vanipy.bidik

/**
 * Where newly recorded audio belongs on a recording's timeline.
 *
 * Dubbing plays the video and records the microphone at the same time, so
 * the audio has to land where the picture was when it was spoken. The
 * player is the clock: every read chunk is written at the offset the
 * player reports, and the running cursor is pulled back to the player
 * whenever the two drift apart (a pause, a seek, a stall, a slow phone),
 * so a long dub cannot slide out of sync by collecting small errors.
 *
 * Kept as plain arithmetic on purpose: the sync rules are the part that
 * can be checked without a phone. Nothing here touches a player, a
 * microphone or a file.
 */
object DubTimeline {
    /** 44.1 kHz mono, the rate the recorder and the encoder both use. */
    const val SAMPLE_RATE = 44_100
    const val CHANNELS = 1
    const val BYTES_PER_SAMPLE = 2

    /**
     * A disagreement this large means the player and the recording are no
     * longer talking about the same moment, so the cursor is snapped to
     * the player. Smaller gaps are ordinary read jitter and are left
     * alone; snapping to them would make the audio stutter.
     */
    const val DRIFT_TOLERANCE_MS = 150L

    fun bytesPerMs(sampleRate: Int = SAMPLE_RATE, channels: Int = CHANNELS): Double =
        sampleRate.toDouble() * channels * BYTES_PER_SAMPLE / 1000.0

    /** Byte position in the spool for a point on the video's timeline. */
    fun byteOffset(
        positionMs: Long,
        sampleRate: Int = SAMPLE_RATE,
        channels: Int = CHANNELS
    ): Long {
        val clamped = positionMs.coerceAtLeast(0L)
        return clamped * sampleRate * channels * BYTES_PER_SAMPLE / 1000L
    }

    /** The video timeline position a spool byte offset sits at. */
    fun positionMsFor(
        byteOffset: Long,
        sampleRate: Int = SAMPLE_RATE,
        channels: Int = CHANNELS
    ): Long {
        val clamped = byteOffset.coerceAtLeast(0L)
        return clamped * 1000L / (sampleRate.toLong() * channels * BYTES_PER_SAMPLE)
    }

    fun msForFrames(frames: Long, sampleRate: Int = SAMPLE_RATE): Long =
        frames.coerceAtLeast(0L) * 1000L / sampleRate

    fun framesForMs(ms: Long, sampleRate: Int = SAMPLE_RATE): Long =
        ms.coerceAtLeast(0L) * sampleRate / 1000L

    fun driftMs(recordedMs: Long, playerMs: Long): Long =
        kotlin.math.abs(recordedMs - playerMs)

    fun needsResync(
        recordedMs: Long,
        playerMs: Long,
        toleranceMs: Long = DRIFT_TOLERANCE_MS
    ): Boolean = driftMs(recordedMs, playerMs) > toleranceMs

    /** Minutes and seconds, the way a player shows a position. */
    fun clock(ms: Long): String {
        val total = ms.coerceAtLeast(0L) / 1000L
        return String.format(java.util.Locale.US, "%d:%02d", total / 60L, total % 60L)
    }

    /**
     * The dub screen's time label: where the picture is and how long it
     * runs. 0.1.27 wrote this only once, when the player finished
     * preparing, so it sat at 0:00 for the whole dub.
     */
    fun label(positionMs: Long, durationMs: Long): String =
        clock(positionMs) + " / " + clock(durationMs)

    /**
     * How many frames of one chunk may be written when the picture is
     * [limitMs] long: a dub never runs past the end of its video, so the
     * last chunk is trimmed instead of making the file longer than the
     * picture.
     */
    fun framesFitting(
        cursorMs: Long,
        frames: Int,
        limitMs: Long,
        sampleRate: Int = SAMPLE_RATE
    ): Int {
        if (limitMs <= 0L || frames <= 0) return frames.coerceAtLeast(0)
        val roomMs = limitMs - cursorMs
        if (roomMs <= 0L) return 0
        val roomFrames = framesForMs(roomMs, sampleRate)
        return minOf(frames.toLong(), roomFrames).toInt()
    }
}

/**
 * The running write position while a dub is being recorded, in
 * microseconds so a chunk's fraction of a millisecond is not thrown away
 * on every read (at 1024 frames a chunk, whole milliseconds alone would
 * lose about 8 ms a minute).
 *
 * [resync] is the whole point: the player's own position wins whenever
 * the two disagree by more than the tolerance, which is what keeps a dub
 * aligned across a pause, a seek backwards, or a phone that stalls.
 */
internal class DubCursor(
    private val sampleRate: Int = DubTimeline.SAMPLE_RATE,
    private val channels: Int = DubTimeline.CHANNELS,
    private val toleranceMs: Long = DubTimeline.DRIFT_TOLERANCE_MS
) {
    private var cursorUs: Long = 0L

    /** Times the player's position overruled the cursor. */
    var resyncs: Int = 0
        private set

    val positionMs: Long get() = cursorUs / 1000L

    /** Byte offset in the spool the next chunk goes to. */
    val byteOffset: Long
        get() = cursorUs * sampleRate / 1_000_000L * channels * DubTimeline.BYTES_PER_SAMPLE

    /** Start again from the player's position (a fresh dub). */
    fun anchor(playerMs: Long) {
        cursorUs = playerMs.coerceAtLeast(0L) * 1000L
    }

    /** Move on by the frames just written. */
    fun advance(frames: Int) {
        if (frames <= 0) return
        cursorUs += frames.toLong() * 1_000_000L / sampleRate
    }

    /** Snap to the player when they disagree; true when it snapped. */
    fun resync(playerMs: Long): Boolean {
        val playerUs = playerMs.coerceAtLeast(0L) * 1000L
        if (kotlin.math.abs(playerUs - cursorUs) <= toleranceMs * 1000L) return false
        cursorUs = playerUs
        resyncs++
        return true
    }
}
