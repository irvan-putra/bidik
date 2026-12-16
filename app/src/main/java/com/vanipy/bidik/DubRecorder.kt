package com.vanipy.bidik

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder

/**
 * Records the microphone while a video plays, into a [DubSpool] laid out
 * on the video's timeline.
 *
 * The player is the clock. Each chunk read from the microphone is written
 * at the position the player reports for that moment, and a cursor that
 * disagrees with the player by more than [DubTimeline.DRIFT_TOLERANCE_MS]
 * is snapped to it - so pausing, seeking backwards or a stalled phone
 * cannot leave the voice trailing the picture.
 *
 * While the picture is paused the microphone keeps being read and thrown
 * away: an AudioRecord that is left unread fills its buffer and then
 * delivers stale audio when playback resumes.
 *
 * One thread, no Android UI: the caller owns the permission check and the
 * player.
 */
internal class DubRecorder(
    private val spool: DubSpool,
    private val isPlaying: () -> Boolean,
    private val playerPositionMs: () -> Long,
    private val limitMs: () -> Long
) {
    private var record: AudioRecord? = null
    private var thread: Thread? = null

    @Volatile private var running = false
    @Volatile private var failed = false

    /** Frames that actually reached the spool. */
    @Volatile var framesWritten: Long = 0L
        private set

    /** Times the player's clock overruled the cursor. */
    @Volatile var resyncs: Int = 0
        private set

    private val cursor = DubCursor(spool.sampleRate, spool.channels)

    /** Builds the microphone source. Throws when the phone refuses it. */
    @SuppressLint("MissingPermission") // The caller checked the runtime grant.
    fun prepare() {
        if (record != null) return
        val min = AudioRecord.getMinBufferSize(
            spool.sampleRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
        )
        val source = AudioRecord(
            MediaRecorder.AudioSource.MIC,
            spool.sampleRate,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
            maxOf(min * 2, FRAMES * DubTimeline.BYTES_PER_SAMPLE * 8)
        )
        check(source.state == AudioRecord.STATE_INITIALIZED) { "the microphone was refused" }
        record = source
    }

    /** Starts capturing; throws if the phone refuses to start the source. */
    fun start() {
        val source = record ?: throw IllegalStateException("prepare() first")
        source.startRecording()
        cursor.anchor(playerPositionMs())
        running = true
        thread = Thread({ loop() }, "bidik-dub").apply { start() }
    }

    /** Stops capturing and returns the frames written. Never throws. */
    fun stop(): Long {
        running = false
        val worker = thread
        if (worker != null) {
            try {
                worker.join(2_000)
            } catch (_: InterruptedException) {
            }
        }
        thread = null
        releaseQuietly()
        return framesWritten
    }

    fun releaseQuietly() {
        running = false
        try {
            record?.stop()
        } catch (_: Exception) {
        }
        try {
            record?.release()
        } catch (_: Exception) {
        }
        record = null
    }

    private fun loop() {
        val buffer = ShortArray(FRAMES)
        try {
            while (running) {
                var read = 0
                val deadline = System.nanoTime() + 500_000_000L
                while (read < FRAMES && running) {
                    val got = record?.read(buffer, read, FRAMES - read) ?: 0
                    if (got <= 0) {
                        if (System.nanoTime() > deadline) {
                            failed = true
                            return
                        }
                        continue
                    }
                    read += got
                }
                if (read <= 0) continue
                if (!isPlaying()) continue
                if (cursor.resync(playerPositionMs())) resyncs++
                val frames = DubTimeline.framesFitting(
                    cursor.positionMs, read, limitMs(), spool.sampleRate
                )
                if (frames > 0) {
                    // Write where the cursor actually is, in bytes, not at
                    // a position rounded back to a whole millisecond: the
                    // rounding made consecutive chunks overlap by a few
                    // samples and put half of them on odd byte offsets.
                    framesWritten += spool.writeAtBytes(cursor.byteOffset, buffer, frames)
                    cursor.advance(frames)
                }
            }
        } catch (_: Exception) {
            // A failed dub must never take the app down: the screen
            // reports that nothing was recorded.
            failed = true
        }
    }

    val hasFailed: Boolean get() = failed

    private companion object {
        /** Frames per read (~23 ms at 44.1 kHz). */
        const val FRAMES = 1_024
    }
}
