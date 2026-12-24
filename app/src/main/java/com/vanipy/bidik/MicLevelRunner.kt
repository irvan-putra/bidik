package com.vanipy.bidik

/**
 * Keeps a level meter fed from the microphone.
 *
 * Two callers: the screens use it while nothing is being recorded, so the
 * meter shows what the microphone hears before a take; and the dub recorder
 * feeds the same meter from the samples it is actually writing, so during a
 * take the bar is the take.
 *
 * The peak marker is held here rather than in the view, because the view is
 * redrawn on every reading and the hold has to survive those redraws.
 */
internal class MicLevelRunner(
    private val source: Int,
    private val sampleRate: Int,
    /**
     * How the runner reads a level.
     *
     * A parameter with a default rather than a property, so the real call is
     * the default and a JVM without a microphone can hand in its own. A
     * property would have left a getter nothing outside the class reads, which
     * is a function the coverage gate counts and the ratchet names.
     */
    private val measure: (Int, Int, Int) -> Int = { s, ms, rate -> MicProbe.measure(s, ms, rate) },
    private val onState: (LevelMeter.State) -> Unit
) {
    @Volatile private var running = false
    private var thread: Thread? = null

    internal val isRunning: Boolean get() = running

    fun start() {
        if (running) return
        running = true
        thread = Thread({
            var held = 0
            var heldAt = 0L
            try {
            while (running) {
                val peak = measure(source, CHUNK_MS, sampleRate)
                val now = System.currentTimeMillis()
                if (peak >= held || now - heldAt > LevelMeter.PEAK_HOLD_MS) {
                    held = peak
                    heldAt = now
                }
                onState(LevelMeter.state(peak, held, now - heldAt))
                try {
                    Thread.sleep(GAP_MS)
                } catch (_: InterruptedException) {
                    break
                }
            }
            } finally {
                // The loop leaving means the runner is not running, whatever
                // stopped it. A thread that has gone must not be reported as
                // live: the meter would look alive with nothing behind it, and
                // a screen would think it had a microphone it does not.
                running = false
            }
        }, "bidik-meter").apply { isDaemon = true; start() }
    }

    fun stop() {
        running = false
        val worker = thread
        thread = null
        if (worker != null) {
            try {
                worker.join(600)
            } catch (_: InterruptedException) {
            }
        }
    }

    companion object {
        /** How long each reading lasts: long enough to catch a word. */
        const val CHUNK_MS = 300

        /** A short rest between readings so the microphone is not hogged. */
        const val GAP_MS = 80L
    }
}
