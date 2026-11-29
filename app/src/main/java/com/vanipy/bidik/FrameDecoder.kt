package com.vanipy.bidik

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import java.util.concurrent.Callable
import java.util.concurrent.FutureTask
import java.util.concurrent.PriorityBlockingQueue
import kotlin.math.max

/**
 * The one frame decoder for the whole app.
 *
 * Why this exists: a phone with a hardware-only video decoder (the
 * Galaxy A24's Helio G99 is one) cannot run two decoder sessions at
 * once. In 0.1.11 the loop search decoded its sampling grid with its
 * own MediaMetadataRetriever while the trim dialog decoded preview and
 * thumbnail frames with another; on the phone every dialog decode then
 * failed for as long as the search ran (the on-device log showed
 * "preview frame failed" about once a second), so the preview never
 * moved. Emulator and host tests use software codecs with no instance
 * limit, which is why no test could see it.
 *
 * Every frame decode in the app - trim preview, thumbnail strip, loop
 * search, GIF export - is queued here with a priority and runs on a
 * single worker, which keeps at most one retriever (one decoder
 * session) open at a time. The interactive preview always jumps the
 * queue; the loop search runs at the lowest priority, so the dialog
 * stays responsive while it samples.
 *
 * Decode failure ladder per request: OPTION_CLOSEST, then
 * OPTION_CLOSEST_SYNC (bidik recordings carry one keyframe per second,
 * so the sync fallback is at most half a second off - acceptable for a
 * preview or a match grid, and better than a failure). If both fail the
 * retriever is rebuilt once (a decoder can wedge mid-file), and while
 * failures persist the decoder fails fast for a short window instead of
 * burning seconds per request. Every final failure lands in the
 * on-device diagnostics log with the requested time and error category.
 */
object FrameDecoder {
    /** Interactive preview: always served first. */
    const val PRIORITY_PREVIEW = 0
    /** Explicit exports: behind the preview, ahead of background work. */
    const val PRIORITY_EXPORT = 1
    /** Thumbnail strip: background, ahead of the loop search. */
    const val PRIORITY_STRIP = 2
    /** Loop search sampling: lowest. */
    const val PRIORITY_ANALYSIS = 3

    /** While a decode failure streak is fresh, requests fail fast. */
    private const val BROKEN_WINDOW_MS = 3_000L

    private class PriTask(
        val priority: Int,
        val seq: Long,
        callable: Callable<Any?>
    ) : FutureTask<Any?>(callable), Comparable<PriTask> {
        override fun compareTo(other: PriTask): Int {
            if (priority != other.priority) return priority - other.priority
            return seq.compareTo(other.seq)
        }
    }

    private val queue = PriorityBlockingQueue<PriTask>()
    private val seq = java.util.concurrent.atomic.AtomicLong(0)

    @Volatile private var appContext: Context? = null

    // ---- worker-only state (never touched off the worker thread) ----
    private var retriever: MediaMetadataRetriever? = null
    private var openPath: String? = null
    private var brokenUntilMs = 0L

    private val worker = Thread {
        while (true) {
            queue.take().run()
        }
    }.apply {
        name = "frame-decoder"
        isDaemon = true
        start()
    }

    /** Lets the worker file decode failures in the on-device log. */
    fun attach(context: Context) {
        appContext = context.applicationContext
    }

    /**
     * Decodes the frame nearest [timeUs], scaled so its width is at
     * most [maxWidthPx], or null when the time cannot be decoded.
     * Blocks the calling thread; call it from a background thread.
     */
    fun frameAt(path: String, timeUs: Long, maxWidthPx: Int, priority: Int): Bitmap? =
        submit(priority) { decodeOnWorker(path, timeUs, maxWidthPx) } as Bitmap?

    /** Clip duration in ms, 0 when unreadable. Blocks the caller. */
    fun durationMs(path: String): Long =
        (submit(PRIORITY_STRIP) { durationOnWorker(path) } as Long)

    /** Releases the decoder session if it is open on [path]. */
    fun closeIfOpen(path: String) {
        submit(PRIORITY_ANALYSIS) {
            if (openPath == path) closeOnWorker()
            null
        }
    }

    private fun submit(priority: Int, callable: Callable<Any?>): Any? {
        val task = PriTask(priority, seq.incrementAndGet(), callable)
        queue.add(task)
        return task.get()
    }

    // ---- worker thread below ----

    private fun ensureOpenOnWorker(path: String): MediaMetadataRetriever? {
        if (openPath == path && retriever != null) return retriever
        closeOnWorker()
        val r = MediaMetadataRetriever()
        return try {
            r.setDataSource(path)
            retriever = r
            openPath = path
            r
        } catch (e: Exception) {
            try { r.release() } catch (_: Exception) { /* best-effort */ }
            null
        }
    }

    private fun closeOnWorker() {
        try { retriever?.release() } catch (_: Exception) { /* best-effort */ }
        retriever = null
        openPath = null
    }

    private fun durationOnWorker(path: String): Long {
        val r = ensureOpenOnWorker(path) ?: return 0L
        return try {
            r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
        } catch (e: Exception) {
            0L
        }
    }

    private fun decodeOnWorker(path: String, timeUs: Long, maxWidthPx: Int): Bitmap? {
        if (System.currentTimeMillis() < brokenUntilMs) return null
        var category = "operation_failed"
        var full = try {
            val r = ensureOpenOnWorker(path)
            if (r == null) {
                null
            } else {
                getFrame(r, timeUs, MediaMetadataRetriever.OPTION_CLOSEST) { category = it }
                    ?: getFrame(r, timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC) { category = it }
            }
        } catch (e: Exception) {
            null
        }
        if (full == null) {
            // A decoder session can wedge mid-file; rebuild it once.
            closeOnWorker()
            full = try {
                val r = ensureOpenOnWorker(path)
                if (r == null) {
                    null
                } else {
                    getFrame(r, timeUs, MediaMetadataRetriever.OPTION_CLOSEST) { category = it }
                        ?: getFrame(r, timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC) { category = it }
                }
            } catch (e: Exception) {
                null
            }
        }
        if (full == null) {
            brokenUntilMs = System.currentTimeMillis() + BROKEN_WINDOW_MS
            appContext?.let {
                DiagLog.log(it, "decode", "frame failed",
                    detail = "t=${timeUs / 1000L} category=$category")
            }
            return null
        }
        brokenUntilMs = 0L
        if (full.width <= maxWidthPx) return full
        val h = max(1, full.height * maxWidthPx / full.width)
        val scaled = Bitmap.createScaledBitmap(full, maxWidthPx, h, true)
        if (scaled != full) full.recycle()
        return scaled
    }

    private inline fun getFrame(
        r: MediaMetadataRetriever,
        timeUs: Long,
        option: Int,
        onError: (String) -> Unit
    ): Bitmap? {
        return try {
            r.getFrameAtTime(timeUs, option)
        } catch (e: Exception) {
            onError(DiagLog.errorCategory(e))
            null
        }
    }
}
