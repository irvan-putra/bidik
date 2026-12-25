package com.vanipy.bidik

/**
 * The phone's microphone, as the recorder's [DubRecorder.Mic].
 *
 * This lives in its own file because it is the one part of the recorder that
 * cannot be measured off a phone: it opens a real [MicCapture], and the two
 * `check` calls are what a refused microphone hits. The recorder itself is
 * measured on a JVM; this half is measured on the emulator by
 * [DubRecorderMicTest], and tools/device-only.txt says so.
 *
 * It is still the same capture: [MicCapture] is the only place a microphone is
 * opened, because this class used to build its own AudioRecord and on his
 * phone that copy returned tens of counts while the camera screen's returned
 * thousands from the same source at the same rate - one evening of patching
 * produced noise, silence and a take 40 dB down.
 */
internal class AudioRecordMic(
    private val sampleRate: Int,
    private val channels: Int,
    private val source: Int
) : DubRecorder.Mic {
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
