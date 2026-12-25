package com.vanipy.bidik

import java.io.Closeable
import java.io.File
import java.io.RandomAccessFile

/**
 * The audio recorded for a dub, held at its timeline positions in one
 * scratch file.
 *
 * A dub is recorded while the picture is played, so the audio is not one
 * continuous take: a pause, a seek back or a stall leaves gaps, and the
 * microphone keeps running in between. Writing each chunk at the byte
 * offset the player's clock points to means the file itself already has
 * the right shape - recorded speech where it was spoken, digital silence
 * everywhere else - so muxing later needs no timeline arithmetic at all.
 *
 * Random access is what makes this work: gaps are never written, so a
 * seek forward leaves a hole that reads back as zeros, and re-recording
 * over a stretch overwrites it in place (the newer take wins).
 *
 * Plain java.io so the write-and-read-back behaviour can be checked
 * without a phone.
 */
internal class DubSpool(
    private val file: File,
    val sampleRate: Int = DubTimeline.SAMPLE_RATE,
    val channels: Int = DubTimeline.CHANNELS,
    // How the scratch file is opened. A parameter so the two failure paths -
    // a sync that fails and a close that fails - can be handed a file handle
    // that does exactly that; on a real phone they are swallowed, and a
    // swallow nobody has ever executed is a swallow nobody knows works.
    open: (File) -> RandomAccessFile = { RandomAccessFile(it, "rw") }
) : Closeable {

    private var out: RandomAccessFile? = open(file)

    /** Frames written so far, across every take. */
    var frames: Long = 0L
        private set

    /** End of the written audio, in bytes; the dub's length on the timeline. */
    var lengthBytes: Long = 0L
        private set

    val durationMs: Long
        get() = DubTimeline.positionMsFor(lengthBytes, sampleRate, channels)

    val closed: Boolean get() = out == null

    /**
     * Writes [frames] frames of interleaved PCM at [positionMs] on the
     * video's timeline. Returns how many frames went in (0 once the spool
     * is closed or there is nothing to write).
     */
    fun writeAt(positionMs: Long, pcm: ShortArray, frames: Int): Int =
        writeAtBytes(DubTimeline.byteOffset(positionMs, sampleRate, channels), pcm, frames)

    /**
     * Writes [frames] frames at an exact byte position. The caller keeps
     * that position on the frame grid; a write that starts mid-sample
     * would tear the audio it lands beside.
     */
    fun writeAtBytes(byteOffset: Long, pcm: ShortArray, frames: Int): Int {
        require(frames >= 0 && frames * channels <= pcm.size) {
            "chunk does not fit the buffer"
        }
        if (frames == 0) return 0
        val raf = out ?: return 0
        val start = byteOffset.coerceAtLeast(0L)
        val bytes = ByteArray(frames * channels * DubTimeline.BYTES_PER_SAMPLE)
        var i = 0
        for (s in 0 until frames * channels) {
            val value = pcm[s].toInt()
            bytes[i++] = (value and 0xFF).toByte()
            bytes[i++] = (value shr 8 and 0xFF).toByte()
        }
        raf.seek(start)
        raf.write(bytes)
        this.frames += frames
        lengthBytes = maxOf(lengthBytes, start + bytes.size)
        return frames
    }

    /**
     * Reads [frames] frames starting at [byteOffset] into [pcm]. Past the
     * end of the written audio the buffer is filled with silence, which
     * is what an undubbed stretch of the timeline sounds like.
     */
    fun read(byteOffset: Long, pcm: ShortArray, frames: Int): Int {
        require(frames >= 0 && frames * channels <= pcm.size) {
            "chunk does not fit the buffer"
        }
        if (frames == 0) return 0
        val samples = frames * channels
        java.util.Arrays.fill(pcm, 0, samples, 0)
        val raf = out ?: return frames
        val start = byteOffset.coerceAtLeast(0L)
        raf.seek(start)
        val bytes = ByteArray(samples * DubTimeline.BYTES_PER_SAMPLE)
        var read = 0
        while (read < bytes.size) {
            val got = raf.read(bytes, read, bytes.size - read)
            if (got <= 0) break
            read += got
        }
        var i = 0
        while (i < read) {
            val lo = bytes[i].toInt() and 0xFF
            val hi = bytes[i + 1].toInt()
            pcm[i / 2] = ((hi shl 8) or lo).toShort()
            i += 2
        }
        return frames
    }

    /** Convenience for a position on the video's timeline. */
    fun readAt(positionMs: Long, pcm: ShortArray, frames: Int): Int =
        read(DubTimeline.byteOffset(positionMs, sampleRate, channels), pcm, frames)

    fun flush() {
        try {
            out?.fd?.sync()
        } catch (_: Exception) {
            // best effort: the data is already in the file
        }
    }

    override fun close() {
        try {
            out?.close()
        } catch (_: Exception) {
            // closing a scratch file must never break a save
        }
        out = null
    }

    /** Removes the scratch file; the dub itself lives in its own MP4. */
    fun delete() {
        close()
        file.delete()
    }

    companion object {
        /**
         * A fresh scratch file for one dub, in the app's cache. Created by
         * the platform so two dubs started in the same millisecond cannot
         * end up sharing one file.
         */
        fun newFile(dir: File): File {
            dir.mkdirs()
            return File.createTempFile("dub-", ".pcm", dir)
        }
    }
}
