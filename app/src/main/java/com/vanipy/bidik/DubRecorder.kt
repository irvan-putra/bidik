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
    private val limitMs: () -> Long,
    /** The sound source. Null means the phone's microphone. A test passes a
     *  generated signal here, so the record-and-spool path can be measured
     *  on a machine with no microphone. */
    private val mic: Mic? = null,
    /** Builds the microphone for a source. A test supplies its own, which is
     *  what makes a mid-take source switch measurable without a phone. */
    private val openMic: ((Int) -> Mic)? = null,
    /** Which microphone source to open first. */
    private var source: Int = MediaRecorder.AudioSource.MIC,
    /**
     * Asked once, from the capture thread, when the take's own first second
     * carries no signal: given the source in use, return the source to
     * switch to, or null to stay. The recorder has already released the
     * microphone when this is called, so a measurement inside it is honest.
     */
    private val chooseSwitch: ((Int, Int) -> Int?)? = null
) {
    /**
     * The one thing the recorder needs from the sound source: interleaved
     * 16-bit frames. [AudioRecord] is the phone's implementation; a test
     *  supplies its own, which is what makes a known tone measurable at the
     *  end of the spool.
     */
    internal interface Mic {
        fun start()
        /** Fills [count] shorts from [offset]; 0 when nothing is ready yet. */
        fun read(buffer: ShortArray, offset: Int, count: Int): Int
        fun release()
    }

    /** The phone's microphone as a [Mic]. */
    /**
     * The microphone, through the same capture the camera screen uses.
     *
     * This class used to build its own AudioRecord. On his phone that copy
     * returned tens of counts while the camera screen's returned thousands
     * from the same source at the same rate, and one evening of patching
     * produced noise, silence and a take 40 dB down. There is no second
     * capture any more: [MicCapture] is the only place a microphone is
     * opened, and both screens go through it.
     */
    private class AudioRecordMic(
        private val sampleRate: Int,
        private val channels: Int,
        private val source: Int
    ) : Mic {
        private val capture = MicCapture(source, sampleRate)

        override fun start() {
            check(capture.open()) { "the microphone was refused" }
            check(capture.start()) { "the microphone was refused" }
        }

        override fun read(buffer: ShortArray, offset: Int, count: Int): Int =
            capture.read(buffer, offset, count)

        override fun release() = capture.release()

        fun routedType(): Int = capture.routedType()
    }

    private var record: Mic? = null
    private var thread: Thread? = null

    @Volatile private var running = false
    @Volatile private var failed = false

    /** Frames that actually reached the spool. */
    @Volatile var framesWritten: Long = 0L
        private set

    /**
     * The loudest sample the microphone handed over, as raw 16-bit
     * amplitude. Logged at the stop so a quiet take can be told apart from
     * a quiet microphone without another round trip.
     */
    @Volatile var micPeak: Int = 0
        private set

    /**
     * Called from the capture thread with the peak of every chunk, so a
     * meter can show the take's own level rather than a second reading of
     * the microphone.
     */
    // @JvmField so a write is a field write and no getter is generated: the
    // only reader is the loop below, in this file. Nothing reflects over it.
    @JvmField
    @Volatile var onLevel: ((Int) -> Unit)? = null

    /** The input device the take is actually recording from, 0 when unknown. */
    fun routedType(): Int = (record as? AudioRecordMic)?.routedType() ?: 0

    /** Chunks read from the microphone, and how many of them carried signal. */
    @Volatile var chunks: Int = 0
        private set

    /** Whether the take changed source after its own first second was silent. */
    @Volatile var switchedSource: Boolean = false
        private set

    /** Whether the take has already asked about moving source. */
    private var switchTried = false

    /** The source the take is reading now, as an AudioSource constant. */
    val currentSource: Int get() = source
    @Volatile var loudChunks: Int = 0
        private set

    /** Times the player's clock overruled the cursor. */
    @Volatile var resyncs: Int = 0
        private set

    private val cursor = DubCursor(spool.sampleRate, spool.channels)

    /** Builds the microphone source. Throws when the phone refuses it. */
    @SuppressLint("MissingPermission") // The caller checked the runtime grant.
    fun prepare() {
        if (record != null) return
        record = mic ?: openMic?.invoke(source)
            ?: AudioRecordMic(spool.sampleRate, spool.channels, source)
    }

    /** Starts capturing; throws if the phone refuses to start the source. */
    fun start() {
        val source = record ?: throw IllegalStateException("prepare() first")
        source.start()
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

    /** Opens the current [source] again after a release. */
    private fun reopen(): Boolean = try {
        val fresh = openMic?.invoke(source)
            ?: AudioRecordMic(spool.sampleRate, spool.channels, source)
        fresh.start()
        record = fresh
        true
    } catch (_: Exception) {
        false
    }

    fun releaseQuietly() {
        running = false
        closeRecord()
    }

    /** Closes the microphone without ending the take. */
    private fun closeRecord() {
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
                // What the microphone actually handed over, before any of
                // the timeline rules below can throw a chunk away.
                var loudest = micPeak
                for (i in 0 until read) {
                    val value = kotlin.math.abs(buffer[i].toInt())
                    if (value > loudest) loudest = value
                }
                micPeak = loudest
                chunks++
                if (loudest >= MicProbe.SILENT_PEAK) loudChunks++
                onLevel?.invoke(loudest)
                // His take at 09:07 was recorded from a source the phone was
                // not feeding, because the source was chosen from a reading
                // taken before he spoke. The take's own first second is the
                // spoken measurement: when it is silent, ask for the other
                // source and carry on writing into the same spool.
                if (!switchTried && !MicProbe.hasSignal(micPeak) &&
                    chunks >= switchAfterChunks
                ) {
                    switchTried = true
                    val previous = source
                    val next = try {
                        // Close the microphone but keep the take running: the
                        // measurement the activity makes needs the microphone
                        // to itself, and the spool is written by the player's
                        // clock, so the take carries on where it left off.
                        closeRecord()
                        chooseSwitch?.invoke(previous, micPeak)
                    } catch (_: Exception) {
                        null
                    }
                    if (next != null && next != previous) {
                        source = next
                        if (reopen()) {
                            switchedSource = true
                        } else {
                            // The other source would not open: go back to the
                            // one that was at least running.
                            source = previous
                            reopen()
                        }
                    } else {
                        reopen()
                    }
                }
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

    /**
     * Chunks to read before asking about the other source: about four tenths
     * of a second. Long enough to know the take is really silent, short enough
     * that the head of the recording is worth keeping.
     */
    private val switchAfterChunks: Int
        get() = maxOf(1, (spool.sampleRate * 2 / maxOf(1, FRAMES)) / 5)

    private companion object {
        /** Frames per read (~23 ms at 44.1 kHz). */
        const val FRAMES = 1_024
    }
}
