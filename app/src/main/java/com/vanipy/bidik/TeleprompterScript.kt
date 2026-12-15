package com.vanipy.bidik

import android.content.Context

/**
 * The script that sits over the camera preview, and the arithmetic
 * behind showing it: how far the text has scrolled at a given moment,
 * how long is left of the clip, and the numbers of the countdown before
 * the recording starts.
 *
 * The screen itself owns the camera and the recorder. Everything here is
 * plain arithmetic and one stored string, so it can be checked on a
 * machine with no camera attached.
 */
object TeleprompterScript {
    /** One clip is 20 seconds; the recorder stops itself there. */
    const val CLIP_MS = 20_000L

    /** The countdown before recording starts, in seconds. */
    const val COUNTDOWN_SECONDS = 3

    /**
     * Time the text holds still at the top before it starts to move, so
     * the first line is read from a standstill rather than mid-scroll.
     */
    const val HOLD_MS = 1_200L

    private const val PREFS = "teleprompter"
    private const val KEY_SCRIPT = "script"
    private const val KEY_HORIZONTAL = "horizontal"

    /** The stored script, or empty when nothing has been typed yet. */
    fun get(context: Context): String =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_SCRIPT, "").orEmpty()

    fun set(context: Context, text: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_SCRIPT, text).apply()
    }

    /** Whether the clip is recorded wide. Horizontal by default: the
     *  script sits in a wide panel above the controls. */
    fun isHorizontal(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_HORIZONTAL, true)

    fun setHorizontal(context: Context, horizontal: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_HORIZONTAL, horizontal).apply()
    }

    /**
     * The rotation, in degrees clockwise, that makes the saved clip play
     * upright.
     *
     * The sensor reports its frames in its own mounting angle, so the
     * rotation needed is the sensor's angle minus however far the phone has
     * been turned away from it. Both cameras use this: the front camera's
     * mirroring flips the picture left to right, which changes no rotation.
     * 0.1.18 added the device angle for the front camera instead, which is
     * right while the phone is upright and 180 degrees wrong once the phone
     * is turned to record a wide clip.
     */
    fun orientationHintDegrees(sensorOrientation: Int, deviceRotationDegrees: Int): Int =
        ((sensorOrientation - deviceRotationDegrees) % 360 + 360) % 360

    /**
     * How far down the text has scrolled, in pixels, [elapsedMs] into the
     * clip.
     *
     * The whole script is spread across the clip: a script longer than
     * the screen has reached its end by the last second, so the speed
     * follows the length of the text instead of a fixed guess that would
     * run short or long. A script that fits on the screen does not move
     * at all, and the first [HOLD_MS] hold it still.
     */
    fun scrollOffsetPx(contentHeightPx: Int, viewportHeightPx: Int, elapsedMs: Long): Int {
        val travel = (contentHeightPx - viewportHeightPx).coerceAtLeast(0)
        if (travel == 0) return 0
        val movingMs = (CLIP_MS - HOLD_MS).coerceAtLeast(1L)
        val moving = (elapsedMs - HOLD_MS).coerceIn(0L, movingMs)
        return (travel.toLong() * moving / movingMs).toInt()
    }

    /** Seconds left in the clip, rounded up, never below zero. */
    fun secondsLeft(elapsedMs: Long): Int {
        val left = CLIP_MS - elapsedMs
        if (left <= 0L) return 0
        return ((left + 999L) / 1000L).toInt()
    }

    /** The countdown before recording: 3, 2, 1, then null (start). */
    fun countdownLabel(step: Int): String? =
        if (step in 1..COUNTDOWN_SECONDS) {
            (COUNTDOWN_SECONDS - step + 1).toString()
        } else {
            null
        }
}
