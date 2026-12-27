package com.vanipy.bidik

import android.media.AudioFormat
import android.media.AudioRecord

/**
 * The microphone as the phone really gives it: a real [AudioRecord], every call of
 * which can fail on a device and none of which a JVM can make fail.
 *
 * Split out of MicCapture.kt, which is measured by JVM tests: opening a microphone,
 * reading its routed device and asking the platform for a minimum buffer size are
 * device calls, and the file they sat in was half provable and half not. MicCapture.kt
 * keeps the session logic a JVM can prove; this half is measured on the emulator by
 * DubRecorderMicTest and is listed in tools/device-only.txt.
 */
internal class RealRecord(source: Int, sampleRate: Int, bytes: Int) : RecordHandle {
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

    companion object {
        /** The smallest buffer this phone accepts for a rate, or 0 when it refuses one. */
        fun minBufferBytes(sampleRate: Int): Int = AudioRecord.getMinBufferSize(
            sampleRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
        )
    }
}
