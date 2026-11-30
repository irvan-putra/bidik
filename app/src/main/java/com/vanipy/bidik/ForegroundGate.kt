package com.vanipy.bidik

/**
 * Pauses the heavy background work (frame decoding for exports, GIFs
 * and the loop search) while Bidik is not on screen.
 *
 * Why: the A24 log shows the process being killed while it was cached
 * in the background - exit=low_memory and exit=excessive_resource_usage
 * at importance 400 - with no export running in the new process. An
 * export or loop search that keeps decoding at full speed after the
 * user switches to another app is exactly what Android kills a cached
 * app for. A paused app costs no CPU, so it is far less likely to be
 * chosen, and the work simply continues when the user comes back.
 * (A foreground service would keep it running, but needs a new
 * permission, which is the owner's call.)
 */
object ForegroundGate {
    @Volatile var foreground: Boolean = true

    /** Blocks the calling worker while the app is in the background. */
    fun await(sleepMs: Long = 250L) {
        while (!foreground) {
            try {
                Thread.sleep(sleepMs)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                return
            }
        }
    }
}
