package com.vanipy.bidik

/**
 * How loud the old sound plays while a dub is being recorded.
 *
 * He asked for this: "seems like you should disable old sound while
 * dubbing". With the speaker playing the old track, the microphone hears
 * it and the new take carries both, which is why the screen used to tell
 * him to wear headphones. Silencing the player removes the cause instead
 * of working around it: the microphone then records only him.
 *
 * The guide track is still available for the case it helps - a dub done
 * in headphones, where hearing the original timing matters and the
 * speaker cannot reach the microphone. That is the toggle, off by
 * default.
 */
object DubAudio {

    /**
     * Player volume for the current moment. Silent while a take is being
     * recorded unless he asked to hear the old sound; full volume the
     * rest of the time, so a paused dub can be listened to.
     */
    fun playerVolume(recording: Boolean, hearOldSound: Boolean): Float =
        if (recording && !hearOldSound) 0f else 1f
}
