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
    /**
     * How long a camera clip runs unless it has been changed: the recorder
     * stops itself at this point.
     */
    const val CLIP_MS = 20_000L

    /**
     * The quick lengths offered beside the typed field, in milliseconds.
     * Five seconds is short enough to rehearse a line; a minute is long
     * enough for a paragraph. They are shortcuts only - the field takes any
     * number between [MIN_CLIP_SECONDS] and [MAX_CLIP_SECONDS].
     */
    val CLIP_CHOICES_MS = longArrayOf(5_000L, 10_000L, 15_000L, 20_000L, 30_000L, 45_000L, 60_000L)

    /**
     * The typed range: 2 s is the shortest clip the camera still fills with
     * usable frames (its first frame lands late), and 5 minutes is the
     * longest a self-stopping clip should run before the file gets big
     * enough to be a mistake rather than a clip.
     */
    const val MIN_CLIP_SECONDS = 2
    const val MAX_CLIP_SECONDS = 300
    const val MIN_CLIP_MS = MIN_CLIP_SECONDS * 1_000L
    const val MAX_CLIP_MS = MAX_CLIP_SECONDS * 1_000L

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
    private const val KEY_TEXT_SIZE = "text_size"
    private const val KEY_OFFSET_X = "offset_x"
    private const val KEY_OFFSET_Y = "offset_y"
    private const val KEY_WIDTH_PERCENT = "width_percent"
    private const val KEY_CLIP_MS = "clip_ms"
    private const val KEY_SPOKEN_SOURCE = "spoken_source"
    private const val KEY_SPOKEN_PEAK = "spoken_peak"

    /** How long a clip runs; [CLIP_MS] until he changes it. */
    fun clipMs(context: Context): Long =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getLong(KEY_CLIP_MS, CLIP_MS)
            .coerceIn(MIN_CLIP_MS, MAX_CLIP_MS)

    fun setClipMs(context: Context, ms: Long) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putLong(KEY_CLIP_MS, ms.coerceIn(MIN_CLIP_MS, MAX_CLIP_MS)).apply()
    }

    /** A typed length in seconds, held inside the range; null if not a number. */
    fun parseClipSeconds(text: String): Int? {
        val typed = text.trim().toIntOrNull() ?: return null
        return typed.coerceIn(MIN_CLIP_SECONDS, MAX_CLIP_SECONDS)
    }

    /** Milliseconds for a typed length, held inside the same range. */
    fun clipMsForSeconds(seconds: Int): Long =
        seconds.coerceIn(MIN_CLIP_SECONDS, MAX_CLIP_SECONDS) * 1_000L

    /** The length in whole seconds, for a button or a status line. */
    fun clipLabel(ms: Long): String = "${ms / 1000}s"

    /** The stored script, or empty when nothing has been typed yet. */
    fun get(context: Context): String =
        // getString's own default covers the missing key, and a stored
        // null is not a thing SharedPreferences holds (putString null
        // removes the key), so the old .orEmpty() arm could never run.
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_SCRIPT, "")!!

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

    /** Text size of the overlay, in sp; the size he last chose. */
    /**
     * The microphone source the last spoken check rated best, and what it
     * measured. A take prefers it: his phone's two sources disagree, and
     * which one is down moves between sessions, so a reading taken while he
     * spoke is worth more than any comparison taken while the room was quiet.
     */
    fun spokenSource(context: Context): Int =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getInt(KEY_SPOKEN_SOURCE, 0)

    fun spokenPeak(context: Context): Int =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getInt(KEY_SPOKEN_PEAK, 0)

    fun setSpokenCheck(context: Context, source: Int, peak: Int) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putInt(KEY_SPOKEN_SOURCE, source)
            .putInt(KEY_SPOKEN_PEAK, peak)
            .apply()
    }

    fun textSize(context: Context): Float =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getFloat(KEY_TEXT_SIZE, 26f)

    fun setTextSize(context: Context, sizeSp: Float) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putFloat(KEY_TEXT_SIZE, sizeSp).apply()
    }

    /** Where he last dragged the overlay, in pixels from its home corner. */
    fun offsetX(context: Context): Int =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getInt(KEY_OFFSET_X, 0)

    fun offsetY(context: Context): Int =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getInt(KEY_OFFSET_Y, 0)

    fun setOffset(context: Context, x: Int, y: Int) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putInt(KEY_OFFSET_X, x).putInt(KEY_OFFSET_Y, y).apply()
    }

    /** How wide the script block is, as a share of the free width. */
    fun widthPercent(context: Context): Int =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getInt(KEY_WIDTH_PERCENT, 100)

    fun setWidthPercent(context: Context, percent: Int) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putInt(KEY_WIDTH_PERCENT, percent).apply()
    }

    /**
     * The rotation, in degrees clockwise, that makes the saved clip play
     * upright, from the camera's own numbers.
     *
     * The front and back cameras do not share a sign. The back camera is
     * the plain difference between the sensor's mounting angle and how far
     * the phone has been turned: upright on a phone whose sensor is mounted
     * at 90 degrees gives 90, and the same phone held wide gives 0. The
     * front camera adds instead of subtracting, which is the documented
     * MediaRecorder orientation for a mirrored camera.
     *
     * Both rules are pinned by what the phone actually produced:
     * 0.1.18 recorded upright in portrait with the front camera (sensor
     * angle alone, device angle 0), and 0.1.19 - which subtracted for the
     * front camera too - produced a wide clip exactly 180 degrees off.
     * Adding for the front camera is the only rule that satisfies both.
     */
    fun orientationHintDegrees(
        sensorOrientation: Int,
        deviceRotationDegrees: Int,
        frontFacing: Boolean
    ): Int = if (frontFacing) {
        ((sensorOrientation + deviceRotationDegrees) % 360 + 360) % 360
    } else {
        ((sensorOrientation - deviceRotationDegrees) % 360 + 360) % 360
    }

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
    fun scrollOffsetPx(contentHeightPx: Int, viewportHeightPx: Int, elapsedMs: Long): Int =
        scrollOffsetPxFor(contentHeightPx, viewportHeightPx, elapsedMs, CLIP_MS)

    /**
     * The same scroll, paced to a clip of [totalMs] rather than the fixed
     * 20 s camera clip.
     *
     * Dubbing reads the same script over a video of any length, so the
     * speed has to follow that video: the text reaches its end as the
     * picture does, instead of racing ahead on a 40 s clip or crawling on
     * a 10 s one.
     */
    fun scrollOffsetPxFor(
        contentHeightPx: Int,
        viewportHeightPx: Int,
        elapsedMs: Long,
        totalMs: Long
    ): Int {
        val travel = (contentHeightPx - viewportHeightPx).coerceAtLeast(0)
        if (travel == 0 || totalMs <= 0L) return 0
        val movingMs = (totalMs - HOLD_MS).coerceAtLeast(1L)
        val moving = (elapsedMs - HOLD_MS).coerceIn(0L, movingMs)
        return (travel.toLong() * moving / movingMs).toInt()
    }

    /** Seconds left in the clip, rounded up, never below zero. */
    fun secondsLeft(elapsedMs: Long, clipMs: Long = CLIP_MS): Int {
        val left = clipMs - elapsedMs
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
