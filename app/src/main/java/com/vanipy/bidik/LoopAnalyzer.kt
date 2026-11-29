package com.vanipy.bidik

import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import java.io.File

/**
 * Samples a saved recording into LoopFinder frames and runs the loop
 * search. Two passes: a coarse pass over the whole clip (5 fps, capped
 * at [MAX_COARSE_FRAMES] frames), then a fine pass (20 fps) around the
 * best candidate's endpoints so the exported loop starts and ends on
 * the closest matching frames, not the nearest coarse sample.
 *
 * When the "system bars: hidden" option crops a band out of the video,
 * the same band is skipped in the matching grids so a clock or icon
 * change there cannot affect the seam score.
 *
 * Sampling can go through an injected [sampler] so every decode shares
 * the app-wide FrameDecoder gate: on phones whose hardware codecs break
 * a second concurrent decoder session (the 0.1.11 preview bug), running
 * this search beside the trim dialog's own retriever is what froze the
 * dialog preview. Without an injected sampler the analyzer keeps its
 * own retriever (tests, CLI use).
 */
object LoopAnalyzer {

    private const val COARSE_FPS = 5
    private const val FINE_FPS = 20
    private const val MAX_COARSE_FRAMES = 400
    private const val REFINE_WINDOW_MS = 400L
    /** Wall-clock limit for one loop search; partial samples are used. */
    /** Cap on the sequential grid extraction (80s at 30fps). */
    // 64x36 keeps small on-screen animations (a few dp of a widget)
    // resolvable in the matching grids; 32x18 averaged them away.
    const val GRID_W = 64
    const val GRID_H = 36

    /** Outcome of one search: the matcher's result plus how it ran. */
    class Analysis(
        val result: LoopFinder.Result,
        val sampledFrames: Int,
        val totalFrames: Int,
        val stoppedEarly: Boolean,
        val cancelled: Boolean,
    )

    /**
     * Pure matching pass over an already-decoded grid sequence (the
     * fast path: FrameDecoder.gridsForAnalysis decodes the clip once,
     * sequentially, so no per-sample seeking happens at all). The
     * coarse pass picks the grid nearest each 5fps tick; the refine
     * windows read the full-rate sequence straight from memory.
     */
    fun analyzeFrames(frames: List<LoopFinder.Frame>): LoopFinder.Result {
        if (frames.size < 3) return LoopFinder.Result(emptyList(), null)
        val stepMs = 1000L / COARSE_FPS
        val coarse = ArrayList<LoopFinder.Frame>()
        var idx = 0
        var tick = 0L
        val last = frames.last().timeMs
        while (tick * stepMs <= last) {
            val target = tick * stepMs
            while (idx + 1 < frames.size &&
                Math.abs(frames[idx + 1].timeMs - target) <= Math.abs(frames[idx].timeMs - target)
            ) {
                idx++
            }
            if (coarse.isEmpty() || coarse.last() !== frames[idx]) coarse.add(frames[idx])
            tick++
        }
        val coarseResult = LoopFinder.find(coarse)
        val top = coarseResult.candidates.firstOrNull() ?: return coarseResult
        val weights = LoopFinder.activityWeights(coarse) ?: return coarseResult
        val refined = refineFromFrames(frames, top, weights) ?: return coarseResult
        val reranked = LoopFinder.rankCandidates(
            listOf(refined) + coarseResult.candidates.drop(1),
            coarseResult.candidates.size
        )
        return LoopFinder.Result(reranked, null)
    }

    /** Endpoint refinement reading the full-rate grid sequence. */
    private fun refineFromFrames(
        all: List<LoopFinder.Frame>,
        coarse: LoopFinder.Candidate,
        weights: DoubleArray
    ): LoopFinder.Candidate? {
        fun window(centerMs: Long): List<LoopFinder.Frame> = all.filter {
            it.timeMs >= centerMs - REFINE_WINDOW_MS && it.timeMs <= centerMs + REFINE_WINDOW_MS
        }
        val startW = window(coarse.startMs)
        val endW = window(coarse.endMs)
        if (startW.isEmpty() || endW.isEmpty()) return null
        val endAnchor = endW.minByOrNull {
            Math.abs(it.timeMs - coarse.endMs)
        } ?: return null
        var bestStart: LoopFinder.Frame? = null
        var bestStartSeam = -1.0
        for (f in startW) {
            val seam = LoopFinder.similarity(f, endAnchor, weights)
            if (seam > bestStartSeam) {
                bestStartSeam = seam
                bestStart = f
            }
        }
        val start = bestStart ?: return null
        var best: LoopFinder.Candidate? = null
        for (f in endW) {
            if (f.timeMs - start.timeMs < LoopFinder.MIN_LOOP_MS) continue
            val seam = LoopFinder.similarity(start, f, weights)
            if (best == null || seam > best.seam) {
                best = LoopFinder.Candidate(start.timeMs, f.timeMs, seam)
            }
        }
        return best
    }

    fun analyze(
        src: File,
        maskTopFraction: Float = 0f,
        maskBottomFraction: Float = 0f,
        durationMs: Long? = null,
        sampler: ((timeUs: Long) -> ByteArray?)? = null,
        onProgress: ((sampled: Int, total: Int) -> Unit)? = null,
        // Post-sampling stages: the seek fallback spends real time in
        // matching and endpoint refinement, and a frozen "sampling N of
        // N" line reads as a hang (the 0.1.13 "seems stuck?" report).
        onStage: ((stage: String, done: Int, total: Int) -> Unit)? = null,
        shouldStop: (() -> Boolean)? = null,
        budgetMs: Long = Long.MAX_VALUE
    ): Analysis {
        val retriever = if (sampler == null) MediaMetadataRetriever() else null
        val startedMs = System.currentTimeMillis()
        var stoppedEarly = false
        var cancelled = false
        try {
            retriever?.setDataSource(src.absolutePath)
            val sample: (Long) -> ByteArray? = sampler
                ?: { timeUs -> sampleGrid(retriever!!, timeUs) }
            val clipMs = durationMs ?: retriever
                ?.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
                ?: return Analysis(LoopFinder.Result(emptyList(), null), 0, 0, false, false)
            val stepMs = 1000L / COARSE_FPS
            val frameCount = ((clipMs / stepMs).toInt() + 1).coerceAtMost(MAX_COARSE_FRAMES)
            val skipTop = (GRID_H * maskTopFraction).toInt()
            val skipBottom = (GRID_H * maskBottomFraction).toInt()
            val frames = ArrayList<LoopFinder.Frame>(frameCount)
            for (k in 0 until frameCount) {
                if (shouldStop?.invoke() == true) { cancelled = true; break }
                if (System.currentTimeMillis() - startedMs > budgetMs) { stoppedEarly = true; break }
                val t = k * stepMs
                if (t >= clipMs) break
                val grid = sample(t * 1000L) ?: break
                frames.add(LoopFinder.Frame(t, GRID_W, GRID_H, grid, skipTop, skipBottom))
                onProgress?.invoke(frames.size, frameCount)
            }
            onStage?.invoke("matching frames", 0, 1)
            val coarse = LoopFinder.find(frames)
            val top = coarse.candidates.firstOrNull()
                ?: return Analysis(coarse, frames.size, frameCount, stoppedEarly, cancelled)
            if (cancelled || stoppedEarly) {
                return Analysis(coarse, frames.size, frameCount, stoppedEarly, cancelled)
            }
            // Refine scores endpoints against the same motion weights the
            // coarse pass found, so a small animated region keeps driving
            // the match at 20 fps too.
            val weights = LoopFinder.activityWeights(frames)
                ?: return Analysis(coarse, frames.size, frameCount, stoppedEarly, cancelled)
            val refined = refine(sample, top, skipTop, skipBottom, weights) { done, total ->
                onStage?.invoke("refining loop edges", done, total)
            } ?: return Analysis(coarse, frames.size, frameCount, stoppedEarly, cancelled)
            // The refined seam is measured at 20 fps: it is the more
            // honest score. A coarse top that only LOOKED seamless at
            // 5 fps (sampling aliasing) must not keep the top slot over
            // a truly seamless span, so re-rank with the refined score
            // instead of blindly prepending it.
            val reranked = LoopFinder.rankCandidates(
                listOf(refined) + coarse.candidates.drop(1),
                coarse.candidates.size
            )
            return Analysis(LoopFinder.Result(reranked, null), frames.size, frameCount, false, false)
        } finally {
            retriever?.release()
        }
    }

    /**
     * Resamples around the coarse endpoints at [FINE_FPS] and returns
     * the strongest pair nearby. The start is chosen first (closest
     * fine frame matching the coarse end), then the end against it.
     */
    private fun refine(
        sample: (Long) -> ByteArray?,
        coarse: LoopFinder.Candidate,
        skipTop: Int,
        skipBottom: Int,
        weights: DoubleArray,
        onSample: ((done: Int, total: Int) -> Unit)? = null
    ): LoopFinder.Candidate? {
        val perWindow = (2 * REFINE_WINDOW_MS / (1000L / FINE_FPS)).toInt() + 1
        var done = 0
        // With the seek fallback each fine frame is its own decode, so
        // this is the slow stage after sampling: report every frame.
        val startGrid = window(sample, coarse.startMs) { n ->
            onSample?.invoke(done + n, 2 * perWindow)
        } ?: return null
        done += startGrid.size
        val endGrid = window(sample, coarse.endMs) { n ->
            onSample?.invoke(done + n, 2 * perWindow)
        } ?: return null
        fun frameAt(t: Long, luma: ByteArray) =
            LoopFinder.Frame(t, GRID_W, GRID_H, luma, skipTop, skipBottom)
        var bestStart: LoopFinder.Frame? = null
        var bestStartSeam = -1.0
        for ((t, luma) in startGrid) {
            val seam = LoopFinder.similarity(
                frameAt(t, luma), frameAt(coarse.endMs, endGrid[0].second), weights
            )
            if (seam > bestStartSeam) {
                bestStartSeam = seam
                bestStart = frameAt(t, luma)
            }
        }
        val start = bestStart ?: return null
        var best: LoopFinder.Candidate? = null
        for ((t, luma) in endGrid) {
            // The fine windows around the coarse endpoints can overlap
            // for short spans; never let the end collapse onto (or
            // before) the start - a zero-length "loop" always matches
            // itself perfectly.
            if (t - start.timeMs < LoopFinder.MIN_LOOP_MS) continue
            val seam = LoopFinder.similarity(start, frameAt(t, luma), weights)
            if (best == null || seam > best.seam) {
                best = LoopFinder.Candidate(start.timeMs, t, seam)
            }
        }
        return best
    }

    /** Frames at [FINE_FPS] within ±[REFINE_WINDOW_MS] of [centerMs]. */
    private fun window(
        sample: (Long) -> ByteArray?,
        centerMs: Long,
        onSample: ((Int) -> Unit)? = null
    ): List<Pair<Long, ByteArray>>? {
        val stepMs = 1000L / FINE_FPS
        val out = ArrayList<Pair<Long, ByteArray>>()
        var t = (centerMs - REFINE_WINDOW_MS).coerceAtLeast(0)
        while (t <= centerMs + REFINE_WINDOW_MS) {
            val grid = sample(t * 1000L) ?: return if (out.isEmpty()) null else out
            out.add(t to grid)
            onSample?.invoke(out.size)
            t += stepMs
        }
        return if (out.isEmpty()) null else out
    }

    /** Decodes the frame nearest [timeUs] and reduces it to a luma grid. */
    internal fun sampleGrid(retriever: MediaMetadataRetriever, timeUs: Long): ByteArray? {
        val bitmap = try {
            retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST)
        } catch (_: Exception) {
            null
        } ?: return null
        return gridOf(bitmap)
    }

    /** Reduces a decoded frame to the luma grid the matcher compares. */
    internal fun gridOf(bitmap: Bitmap): ByteArray {
        val grid = Bitmap.createScaledBitmap(bitmap, GRID_W, GRID_H, true)
        if (grid != bitmap) bitmap.recycle()
        val pixels = IntArray(GRID_W * GRID_H)
        grid.getPixels(pixels, 0, GRID_W, 0, 0, GRID_W, GRID_H)
        grid.recycle()
        val luma = ByteArray(pixels.size)
        for (i in pixels.indices) {
            val p = pixels[i]
            luma[i] = (((p shr 16 and 0xFF) + (p shr 8 and 0xFF) + (p and 0xFF)) / 3).toByte()
        }
        return luma
    }
}
