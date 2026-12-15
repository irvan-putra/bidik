package com.vanipy.bidik

/**
 * The native noise remover.
 *
 * rnnoise (Xiph/Mozilla, BSD-3-Clause) is a small recurrent network plus a
 * pitch filter built for speech in a room. It is the reason this app now
 * ships a compiled library: nothing in the Android framework can clean a
 * saved file's audio, and the pure-Kotlin alternatives are the cruder
 * spectral estimators rnnoise was designed to beat.
 *
 * Shape of the thing: 48 kHz mono, exactly 480 samples (10 ms) per call.
 * [available] is false on a phone whose ABI has no library, and the
 * feature then says so instead of crashing.
 */
object Rnnoise {

    const val FRAME = 480
    const val SAMPLE_RATE = 48_000

    val available: Boolean = try {
        System.loadLibrary("bidikrnnoise")
        true
    } catch (e: Throwable) {
        false
    }

    /** A fresh denoiser; free it with [destroy]. 0 means it failed. */
    fun create(): Long = if (available) nativeCreate() else 0L

    /**
     * Denoises one frame in place. Returns rnnoise's voice-activity
     * probability (0..32767), or a negative number on a bad call.
     */
    fun process(handle: Long, pcm: ShortArray): Int =
        if (available && handle != 0L) nativeProcess(handle, pcm) else -1

    fun destroy(handle: Long) {
        if (available && handle != 0L) nativeDestroy(handle)
    }

    private external fun nativeCreate(): Long

    private external fun nativeDestroy(handle: Long)

    private external fun nativeProcess(handle: Long, pcm: ShortArray): Int
}
