package com.vanipy.bidik

import android.content.Context
import android.graphics.Bitmap
import java.io.File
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
    /**
     * The home screen's seam defaults: one preview frame and one coarse grid.
     *
     * They live here because the calls need a real decoder, and the screen's file is
     * measured by JVM tests where a default sitting there could never be reached.
     */
    internal val previewFrame: (File, Long, Int) -> Bitmap? = { file, timeMs, width ->
        frameAt(file.absolutePath, timeMs * 1000L, width, PRIORITY_PREVIEW)
    }

    internal val gridForSeam: (File, Long) -> ByteArray? = { file, timeMs ->
        frameAt(file.absolutePath, timeMs * 1000L, 320, PRIORITY_EXPORT)
            ?.let { LoopSampler.gridOf(it) }
    }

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

    /**
     * Whether the file the retriever has open carries a video track at all.
     *
     * A frame request on a file with no video answers nothing or throws, and neither says the decoder is
     * broken - it says the file has no picture. Only a file that claims to have video can fail to give a
     * frame in a way that means the decoder needs a rest.
     */
    private var openHasVideo = true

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
            openHasVideo = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO) != "no"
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
        openHasVideo = true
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
        ForegroundGate.await()
        if (System.currentTimeMillis() < brokenUntilMs) return null
        var category = "operation_failed"
        // A null frame means one of two different things and only one is a fault. A file the retriever
        // will not open is a fault. A frame request that answers nothing, or throws, on a file with no
        // video track at all is not - that is a file with no picture in it, which is a normal thing to
        // hand a decoder (a voice memo, a sound-only recording). Arming the window for that is what made
        // the next video the user opened refuse to decode for three seconds.
        var openFailed = false
        var frameThrew = false
        var full = try {
            val r = ensureOpenOnWorker(path)
            if (r == null) {
                openFailed = true
                null
            } else {
                getFrame(r, timeUs, MediaMetadataRetriever.OPTION_CLOSEST) { category = it; frameThrew = true }
                    ?: getFrame(r, timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC) {
                        category = it
                        frameThrew = true
                    }
            }
        } catch (e: Exception) {
            frameThrew = true
            null
        }
        if (full == null) {
            // A decoder session can wedge mid-file; rebuild it once.
            closeOnWorker()
            full = try {
                val r = ensureOpenOnWorker(path)
                if (r == null) {
                    openFailed = true
                    null
                } else {
                    getFrame(r, timeUs, MediaMetadataRetriever.OPTION_CLOSEST) { category = it; frameThrew = true }
                        ?: getFrame(r, timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC) {
                            category = it
                            frameThrew = true
                        }
                }
            } catch (e: Exception) {
                frameThrew = true
                null
            }
        }
        if (full == null) {
            if (openFailed || (frameThrew && openHasVideo)) {
                brokenUntilMs = System.currentTimeMillis() + BROKEN_WINDOW_MS
            }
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

    /** One decoded frame reduced to its luma grid, with its clip time. */
    class TimedGrid(val timeMs: Long, val luma: ByteArray)

    /**
     * Decodes the whole clip ONCE, sequentially, and reduces every
     * frame to a luma grid: the loop search's fast path. Per-sample
     * seeking (the 0.1.12 path) makes every 5fps sample decode from
     * the previous keyframe again, minutes on a hardware decoder; one
     * sequential pass costs the clip's frame count exactly once. Runs
     * as a single worker task so the one-decoder-session rule still
     * holds; it stops early (partial grids stay usable) when the
     * caller cancels, the budget runs out, the grid cap is hit, or a
     * preview/export decode is waiting behind it. Null means the
     * sequential path failed and the caller should fall back to
     * per-sample seeking.
     */
    fun gridsForAnalysis(
        path: String,
        gridW: Int,
        gridH: Int,
        maxGrids: Int,
        budgetMs: Long,
        onProgress: (done: Int, total: Int) -> Unit,
        shouldStop: () -> Boolean
    ): List<TimedGrid>? =
        submit(PRIORITY_ANALYSIS) {
            extractGridsOnWorker(path, gridW, gridH, maxGrids, budgetMs, onProgress, shouldStop)
        } as List<TimedGrid>?

    private fun extractGridsOnWorker(
        path: String,
        gridW: Int,
        gridH: Int,
        maxGrids: Int,
        budgetMs: Long,
        onProgress: (done: Int, total: Int) -> Unit,
        shouldStop: () -> Boolean
    ): List<TimedGrid>? {
        closeOnWorker()
        val extractor = android.media.MediaExtractor()
        var codec: android.media.MediaCodec? = null
        try {
            extractor.setDataSource(path)
            var track = -1
            var format: android.media.MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val f = extractor.getTrackFormat(i)
                val mime = f.getString(android.media.MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("video/")) {
                    track = i
                    format = f
                    break
                }
            }
            if (track < 0 || format == null) return null
            extractor.selectTrack(track)
            val durationUs =
                if (format.containsKey(android.media.MediaFormat.KEY_DURATION)) {
                    format.getLong(android.media.MediaFormat.KEY_DURATION)
                } else 0L
            val total = if (durationUs > 0) {
                (durationUs / 1_000_000.0 * CaptureEngine.FRAME_RATE).toInt() + 1
            } else 0
            val c = android.media.MediaCodec.createDecoderByType(
                format.getString(android.media.MediaFormat.KEY_MIME)!!
            )
            codec = c
            c.configure(format, null, null, 0)
            c.start()
            val out = ArrayList<TimedGrid>()
            val info = android.media.MediaCodec.BufferInfo()
            val deadline = System.currentTimeMillis() + budgetMs
            var inputDone = false
            var outputDone = false
            while (!outputDone) {
                if (shouldStop()) break
                ForegroundGate.await()
                if (System.currentTimeMillis() > deadline) break
                // A waiting preview or export decode preempts the pass:
                // the trim dialog stays responsive, the search works
                // with the grids it has.
                val head = queue.peek()
                if (head != null && head.priority < PRIORITY_ANALYSIS) break
                if (!inputDone) {
                    when (val idx = c.dequeueInputBuffer(10_000)) {
                        in 0..Int.MAX_VALUE -> {
                            val buf = c.getInputBuffer(idx)!!
                            buf.clear()
                            val n = extractor.readSampleData(buf, 0)
                            if (n < 0) {
                                c.queueInputBuffer(
                                    idx, 0, 0, 0,
                                    android.media.MediaCodec.BUFFER_FLAG_END_OF_STREAM
                                )
                                inputDone = true
                            } else {
                                c.queueInputBuffer(idx, 0, n, extractor.sampleTime, 0)
                                extractor.advance()
                            }
                        }
                    }
                }
                val o = c.dequeueOutputBuffer(info, 10_000)
                if (o >= 0) {
                    if (info.size > 0) {
                        val img = try { c.getOutputImage(o) } catch (e: Exception) { null }
                        if (img != null) {
                            try {
                                out.add(
                                    TimedGrid(
                                        info.presentationTimeUs / 1000L,
                                        lumaGridOf(img, gridW, gridH)
                                    )
                                )
                            } finally {
                                img.close()
                            }
                        }
                    }
                    c.releaseOutputBuffer(o, false)
                    onProgress(out.size, if (total > 0) total else out.size)
                    if (info.flags and android.media.MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0 ||
                        out.size >= maxGrids
                    ) {
                        outputDone = true
                    }
                }
            }
            return out
        } catch (e: Exception) {
            return null
        } finally {
            try { codec?.stop() } catch (_: Exception) { }
            try { codec?.release() } catch (_: Exception) { }
            extractor.release()
        }
    }

    /**
     * Reduces a decoder Image's luma plane to a grid by 2x2 sampling
     * per cell: matching grids need stability, not exact averages,
     * and a full per-pixel pass over 1080p frames would take minutes.
     */
    private fun lumaGridOf(img: android.media.Image, gridW: Int, gridH: Int): ByteArray {
        val plane = img.planes[0]
        val rowStride = plane.rowStride
        val pixelStride = plane.pixelStride
        val buf = plane.buffer
        val w = img.width
        val h = img.height
        val out = ByteArray(gridW * gridH)
        for (gy in 0 until gridH) {
            val y0 = gy * h / gridH
            val y1 = (gy + 1) * h / gridH
            val yStep = ((y1 - y0) / 2).coerceAtLeast(1)
            for (gx in 0 until gridW) {
                val x0 = gx * w / gridW
                val x1 = (gx + 1) * w / gridW
                val xStep = ((x1 - x0) / 2).coerceAtLeast(1)
                var sum = 0
                var n = 0
                var y = y0
                while (y < y1) {
                    var x = x0
                    while (x < x1) {
                        sum += buf.get(y * rowStride + x * pixelStride).toInt() and 0xFF
                        n++
                        x += xStep
                    }
                    y += yStep
                }
                out[gy * gridW + gx] = (sum / n.coerceAtLeast(1)).toByte()
            }
        }
        return out
    }
}
