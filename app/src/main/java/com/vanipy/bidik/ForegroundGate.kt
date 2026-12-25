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
 * Since 0.1.17 an export holds [ExportService] (a foreground service,
 * authorized by the owner), and decoding then runs in the background
 * too; this pause stays as the fallback when the service cannot start,
 * and for the loop search, which is not an export.
 */
object ForegroundGate {
    // @JvmField so a read is a field read and no getter is generated: the
    // accessor had no caller anywhere, and the gate counted it as uncovered
    // code. Nothing reflects over this member and the object is never
    // serialised, so the ABI change reaches no one.
    @JvmField
    @Volatile
    var foreground: Boolean = true

    /** Blocks the calling worker while the app is in the background. */
    fun await(sleepMs: Long = 250L) {
        while (!foreground && !ExportService.keepAlive) {
            try {
                Thread.sleep(sleepMs)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                return
            }
        }
    }
}
