package com.vanipy.bidik

import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder

/**
 * The one place the app opens a microphone.
 *
 * Until now there were two: the camera screen's probe (`MicProbe`) and the
 * dub recorder's own copy of the same construction. On his phone the probe
 * returns thousands and the dub's copy returns tens - same source, same
 * rate, same read - which is a difference nobody should have to reason
 * about. The camera path's capture is the one that works on his phone, so
 * it is the one both call now: one construction, one buffer size rule, one
 * read loop, one release.
 *
 * Plain 16-bit mono, which is what every caller here wants: the probe
 * measures a peak and the dub writes frames on the timeline.
 */
/**
 * What a probe needs from a microphone session, so a test can hand it one that answers
 * without an AudioRecord. [MicCapture] is the real implementation and the only one the app
 * builds; the interface exists because opening a microphone is the one thing a JVM test
 * cannot do, and every arm of the probe's loop deserves to be proven.
 */
internal interface MicSession {
    fun open(): Boolean
    fun start(): Boolean
    fun read(buffer: ShortArray, offset: Int, count: Int): Int
    fun routedType(): Int
    fun release()
}

/**
 * One open microphone, as this class uses it.
 *
 * The interface exists because every call on it can fail on a phone - the
 * constructor throws when the source is refused, startRecording throws when the
 * device is busy, stop and release throw when the session died underneath - and
 * a JVM cannot make an AudioRecord do any of that. [RealRecord] is the only
 * implementation the app builds.
 */
internal interface RecordHandle {
    val state: Int
    fun start()
    fun read(buffer: ShortArray, offset: Int, count: Int): Int
    fun routedType(): Int
    fun stop()
    fun release()
}

private class RealRecord(source: Int, sampleRate: Int, bytes: Int) : RecordHandle {
    private val record = AudioRecord(
        source, sampleRate, AudioFormat.CHANNEL_IN_MONO,
        AudioFormat.ENCODING_PCM_16BIT, bytes
    )

    override val state: Int get() = record.state
    override fun start() = record.startRecording()
    override fun read(buffer: ShortArray, offset: Int, count: Int): Int =
        record.read(buffer, offset, count)
    override fun routedType(): Int = record.routedDevice?.type ?: 0
    override fun stop() = record.stop()
    override fun release() = record.release()
}

internal class MicCapture(
    private val source: Int = MediaRecorder.AudioSource.MIC,
    private val sampleRate: Int = MicProbe.SAMPLE_RATE
) : MicSession {
    private var record: RecordHandle? = null

    /** How a handle is opened. The one thing a test replaces. */
    @JvmField
    internal var openRecord: (Int, Int, Int) -> RecordHandle = { src, rate, bytes ->
        RealRecord(src, rate, bytes)
    }

    /** Opens the microphone. Returns false when the phone refuses it. */
    override fun open(): Boolean {
        val min = AudioRecord.getMinBufferSize(
            sampleRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
        )
        if (min <= 0) return false
        val bytes = maxOf(min * 2, FRAME_BYTES * 8)
        val opened = try {
            @Suppress("MissingPermission") // every caller checks the grant first
            openRecord(source, sampleRate, bytes)
        } catch (_: Exception) {
            return false
        }
        if (opened.state != AudioRecord.STATE_INITIALIZED) {
            try {
                opened.release()
            } catch (_: Exception) {
            }
            return false
        }
        record = opened
        return true
    }

    /** Starts capture. Returns false when the phone refuses to start it. */
    override fun start(): Boolean {
        val opened = record ?: return false
        return try {
            opened.start()
            true
        } catch (_: Exception) {
            false
        }
    }

    /** Reads up to [count] samples into [buffer] at [offset]; 0 or less is nothing. */
    override fun read(buffer: ShortArray, offset: Int, count: Int): Int =
        record?.read(buffer, offset, count) ?: 0

    /**
     * The input device the recorder actually routed from, as an
     * AudioDeviceInfo type, or 0 when it cannot say. A dead reading from the
     * wrong device and a dead reading from the right one look identical in
     * the level alone.
     */
    override fun routedType(): Int = try {
        record?.routedType() ?: 0
    } catch (_: Exception) {
        0
    }

    override fun release() {
        val opened = record
        record = null
        if (opened == null) return
        try {
            opened.stop()
        } catch (_: Exception) {
        }
        try {
            opened.release()
        } catch (_: Exception) {
        }
    }

    companion object {
        /** Samples per read: about 23 ms at 44.1 kHz, 64 ms at 16 kHz. */
        private const val FRAME_SAMPLES = 1_024
        private const val FRAME_BYTES = FRAME_SAMPLES * 2

        /**
         * Peak of [source] over [millis], or -1 when the phone will not open
         * or start it. The microphone is released before returning, so a
         * recorder that follows is not competing for it.
         */
        fun measurePeak(
            source: Int,
            millis: Int = 200,
            sampleRate: Int = MicProbe.SAMPLE_RATE,
            captureFactory: (Int, Int) -> MicSession = { src, rate -> MicCapture(src, rate) },
            onLevel: (Int) -> Unit = {}
        ): Int {
            val capture = captureFactory(source, sampleRate)
            if (!capture.open()) return -1
            if (!capture.start()) {
                capture.release()
                return -1
            }
            return try {
                val buffer = ShortArray(sampleRate / 10) // 100 ms
                var peak = 0
                val deadline = System.currentTimeMillis() + millis
                while (System.currentTimeMillis() < deadline) {
                    val read = capture.read(buffer, 0, buffer.size)
                    if (read > 0) {
                        val chunk = MicProbe.peakOf(buffer, read)
                        peak = maxOf(peak, chunk)
                        onLevel(chunk)
                    }
                }
                peak
            } catch (_: Exception) {
                -1
            } finally {
                capture.release()
            }
        }
    }
}
