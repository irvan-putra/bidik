package com.vanipy.bidik

/**
 * When the muxer starts, kept where a JVM test can prove it.
 *
 * CaptureEngine needs a real MediaMuxer, encoder and GL surface, so it is measured on a device and
 * only there - which left the one piece of it that decides whether a sample is written or dropped
 * proved by nothing at all. The rule is plain counting: the muxer starts once every track it is
 * waiting for has been registered, and it starts only once. It lives here so a unit test proves
 * every ordering in seconds: a take with no sound, a take that waits for sound, and a take whose
 * sound failed and must not wait for a track that will never come.
 *
 * The lock belongs to the caller. CaptureEngine already serialises the muxer with muxLock, and this
 * takes no lock of its own so the two can never be taken in a different order.
 */
internal class MuxTrackBook {
    private var expected = 1
    private var added = 0

    /** Whether the muxer has been started. Read from the video and audio threads alike. */
    @Volatile
    var started = false
        private set

    /** How many tracks the muxer waits for: two when sound is attached, one when it is not. */
    fun expectAudio(attached: Boolean) {
        expected = if (attached) 2 else 1
    }

    /** Records a registered track. True when this registration is the one that starts the muxer. */
    fun trackAdded(): Boolean {
        added++
        return !started && added >= expected
    }

    /**
     * Sound failed to start or ran into trouble: the take continues video-only, so the muxer stops
     * waiting for a track that will never arrive. True when that starts it with what it has.
     */
    fun audioDropped(): Boolean {
        expected = 1
        return !started && added >= 1
    }

    /** The muxer was started. */
    fun markStarted() {
        started = true
    }

    /** The muxer is gone; the next take counts from nothing again. */
    fun reset() {
        expected = 1
        added = 0
        started = false
    }
}
