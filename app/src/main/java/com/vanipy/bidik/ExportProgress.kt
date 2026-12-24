package com.vanipy.bidik

/**
 * Live progress of one export (GIF, copy-cut MP4, or re-encoded MP4).
 *
 * The export thread calls [plan], [advance] and [frames]; the UI polls
 * [snapshot] on a timer, so a slow encode still shows a moving clock
 * and a live estimate between frames. Pure Kotlin with an injectable
 * clock so the numbers are unit-tested without a device.
 *
 * The speed is measured over the last few seconds of frames, not the
 * whole run, so the estimate follows the phone (a thermal-throttled
 * A24 slows down mid-export) instead of averaging in a fast start.
 */
class ExportProgress(
    private val title: String,
    private val clock: () -> Long = { System.currentTimeMillis() },
) {
    data class Snapshot(
        val title: String,
        /** "pass 2 of 3: re-encoding video frames" */
        val stage: String,
        /** 0..100, or -1 while there is nothing to measure yet. */
        val percent: Int,
        /** "frame 54 of 228" or "" before the first count arrives. */
        val frames: String,
        /** "3.1 frames/s", or "measuring speed..." */
        val speed: String,
        /** "about 56 s left", or "estimating time left..." */
        val eta: String,
        /** "12 s elapsed" */
        val elapsed: String,
    ) {
        /** The whole thing as plain lines, for the status text and logs. */
        fun text(): String = listOf("$title: $stage", frames, speed, eta, elapsed)
            .filter { it.isNotEmpty() }
            .joinToString("\n")
    }

    private val startedAt = clock()
    private var stages: List<String> = emptyList()
    private var stageIndex = -1
    private var stageName = "opening the recording"
    private var done = 0L
    private var total = 0L
    private val samples = ArrayDeque<LongArray>() // [timeMs, done]

    @Synchronized
    fun plan(names: List<String>) {
        stages = names
        stageIndex = -1
    }

    /** Moves to the next planned pass and resets the frame count. */
    @Synchronized
    fun advance() {
        stageIndex++
        // One comparison, not getOrElse and not a range check: stageIndex starts
        // at -1 and only ever goes up here, so it can never be below zero. The
        // only question is whether it has run past the last planned pass, and a
        // single upper-bound test is the only form with no arm that cannot happen.
        if (stageIndex < stages.size) stageName = stages[stageIndex]
        done = 0
        total = 0
        samples.clear()
    }

    @Synchronized
    fun frames(doneFrames: Long, totalFrames: Long) {
        done = doneFrames
        total = totalFrames
        val now = clock()
        samples.addLast(longArrayOf(now, doneFrames))
        while (samples.size > 2 && now - samples.first()[0] > WINDOW_MS) samples.removeFirst()
    }

    @Synchronized
    fun snapshot(): Snapshot {
        val now = clock()
        val elapsedMs = (now - startedAt).coerceAtLeast(0)
        val stage = if (stageIndex >= 0 && stages.isNotEmpty())
            "pass ${stageIndex + 1} of ${stages.size}: $stageName" else stageName
        val counting = total > 0
        val percent = if (counting) (done * 100 / total).toInt().coerceIn(0, 100) else -1
        val rate = rate(now)
        val speed = when {
            !counting -> ""
            rate == null -> "measuring speed..."
            else -> "${"%.1f".format(java.util.Locale.US, rate)} frames/s"
        }
        val eta = when {
            !counting -> ""
            done >= total -> "finishing this pass"
            // rate() only returns a value when the window moved forward and
            // frames went up, so a rate it hands back is always positive and
            // there is no zero arm to test here.
            rate == null -> "estimating time left..."
            else -> "about ${duration(((total - done) / rate * 1000).toLong())} left"
        }
        return Snapshot(
            title = title,
            stage = stage,
            percent = percent,
            frames = if (counting) "frame $done of $total" else "",
            speed = speed,
            eta = eta,
            elapsed = "${duration(elapsedMs)} elapsed",
        )
    }

    /** Frames per second over the recent window, with the wait since the
     *  last frame counted in, so a stall pulls the estimate down. Null
     *  until two frames were seen. */
    private fun rate(now: Long): Double? {
        if (samples.size < 2) return null
        val first = samples.first()
        val last = samples.last()
        val dn = last[1] - first[1]
        val dt = maxOf(now, last[0]) - first[0]
        if (dt <= 0 || dn <= 0) return null
        return dn * 1000.0 / dt
    }

    companion object {
        const val WINDOW_MS = 6000L

        /** "7 s", "1 min 05 s". */
        fun duration(ms: Long): String {
            val s = (ms + 500) / 1000
            return if (s < 60) "$s s" else "${s / 60} min ${"%02d".format(s % 60)} s"
        }
    }
}
