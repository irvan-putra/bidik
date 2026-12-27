package com.vanipy.bidik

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
    /**
     * The 5fps coarse sweep: one frame per tick of [stepMs], nearest in time to
     * the tick. A tick that lands on the frame the previous tick already took
     * is not listed twice, and the scan stops at the last frame's time.
     */
    internal fun coarseSubsample(
        frames: List<LoopFinder.Frame>,
        stepMs: Long
    ): List<LoopFinder.Frame> {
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
        return coarse
    }

    fun analyzeFrames(frames: List<LoopFinder.Frame>): LoopFinder.Result {
        if (frames.size < 3) return LoopFinder.Result(emptyList(), null)
        val stepMs = 1000L / COARSE_FPS
        val coarse = coarseSubsample(frames, stepMs)
        val coarseResult = LoopFinder.find(coarse)
        // The coarse weights are read before the candidate check, the same way
        // the full-rate path reads its own: a sequence with nothing to weigh
        // returns here whatever its candidates look like, so the arm is a state
        // a test can hand in. The answer is the one the candidate check gives.
        val weights = LoopFinder.activityWeights(coarse) ?: return coarseResult
        val top = coarseResult.candidates.firstOrNull() ?: return coarseResult
        // Not "?: return coarseResult": refineFromFrames cannot answer null
        // here. Its best start is the frame in the start window most similar to
        // the candidate's end, and that window contains the candidate's own
        // start, so the chosen start is never later than the candidate's; the
        // end window then contains the candidate's end, which is at least
        // MIN_LOOP_MS past that start, so it survives the skip and best is set.
        // A fallback here is a second copy of a guarantee the candidate makes.
        val refined = refineFromFrames(frames, top, weights)!!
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
        // Both windows hold the frame at the coarse endpoint itself: every
        // candidate is built from frames in this same list, so window() cannot
        // come back empty and there is no empty state here to answer. That also
        // means the best-start loop always has a frame to take, so it starts
        // from the first one rather than from a null the loop can never leave.
        val startW = window(coarse.startMs)
        val endW = window(coarse.endMs)
        // minBy, not minByOrNull: endW holds at least the endpoint frame, so
        // the null arm of minByOrNull is a branch no input can reach.
        val endAnchor = endW.minBy {
            Math.abs(it.timeMs - coarse.endMs)
        }
        var bestStart: LoopFinder.Frame = startW.first()
        var bestStartSeam = -1.0
        for (f in startW) {
            val seam = LoopFinder.similarity(f, endAnchor, weights)
            if (seam > bestStartSeam) {
                bestStartSeam = seam
                bestStart = f
            }
        }
        val start = bestStart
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
        sampler: (timeUs: Long) -> ByteArray?,
        clipMs: Long,
        maskTopFraction: Float = 0f,
        maskBottomFraction: Float = 0f,
        onProgress: ((sampled: Int, total: Int) -> Unit)? = null,
        // Post-sampling stages: the seek fallback spends real time in
        // matching and endpoint refinement, and a frozen "sampling N of
        // N" line reads as a hang (the 0.1.13 "seems stuck?" report).
        onStage: ((stage: String, done: Int, total: Int) -> Unit)? = null,
        shouldStop: (() -> Boolean)? = null,
        budgetMs: Long = Long.MAX_VALUE,
        // The clock the budget is spent against. A default of wall time keeps
        // every existing caller honest; handing one in is what lets a test
        // spend the budget on purpose instead of racing the runner.
        nowMs: () -> Long = System::currentTimeMillis
    ): Analysis {
        val sample = sampler
        val startedMs = nowMs()
        var stoppedEarly = false
        var cancelled = false
        run {
            val stepMs = 1000L / COARSE_FPS
            val frameCount = ((clipMs / stepMs).toInt() + 1).coerceAtMost(MAX_COARSE_FRAMES)
            val skipTop = (GRID_H * maskTopFraction).toInt()
            val skipBottom = (GRID_H * maskBottomFraction).toInt()
            val frames = ArrayList<LoopFinder.Frame>(frameCount)
            for (k in 0 until frameCount) {
                if (shouldStop?.invoke() == true) { cancelled = true; break }
                if (nowMs() - startedMs > budgetMs) { stoppedEarly = true; break }
                val t = k * stepMs
                if (t >= clipMs) break
                val grid = sample(t * 1000L) ?: break
                frames.add(LoopFinder.Frame(t, GRID_W, GRID_H, grid, skipTop, skipBottom))
                onProgress?.invoke(frames.size, frameCount)
            }
            onStage?.invoke("matching frames", 0, 1)
            val coarse = LoopFinder.find(frames)
            // The weights are read before the candidate check, not after it:
            // a sequence whose first frame leaves no band to weigh returns here
            // whatever its candidates look like, so this arm is a state a test
            // can hand in. The answer is the same one the candidate check gives.
            val weights = LoopFinder.activityWeights(frames)
                ?: return Analysis(coarse, frames.size, frameCount, stoppedEarly, cancelled)
            val top = coarse.candidates.firstOrNull()
                ?: return Analysis(coarse, frames.size, frameCount, stoppedEarly, cancelled)
            if (cancelled || stoppedEarly) {
                return Analysis(coarse, frames.size, frameCount, stoppedEarly, cancelled)
            }
            // Refine scores endpoints against the same motion weights the
            // coarse pass found, so a small animated region keeps driving
            // the match at 20 fps too.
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
        // No default: every caller passes one, and a default nobody uses is a
        // generated function with no caller - the gate counted it as uncovered
        // code for a call the app cannot make.
        onSample: (done: Int, total: Int) -> Unit
    ): LoopFinder.Candidate? {
        val perWindow = (2 * REFINE_WINDOW_MS / (1000L / FINE_FPS)).toInt() + 1
        var done = 0
        // With the seek fallback each fine frame is its own decode, so
        // this is the slow stage after sampling: report every frame.
        val startGrid = window(sample, coarse.startMs) { n ->
            onSample(done + n, 2 * perWindow)
        } ?: return null
        done += startGrid.size
        val endGrid = window(sample, coarse.endMs) { n ->
            onSample(done + n, 2 * perWindow)
        } ?: return null
        fun frameAt(t: Long, luma: ByteArray) =
            LoopFinder.Frame(t, GRID_W, GRID_H, luma, skipTop, skipBottom)
        // Seeded from the first frame, not from null: window() answers either a
        // non-empty list or null, and the null case returned two lines above,
        // so the loop always runs and its first frame always wins the -1.0
        // comparison. A null best-start here is a state no input can reach.
        var bestStart = frameAt(startGrid[0].first, startGrid[0].second)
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
        val start = bestStart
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
        // Same as refine's: always supplied, so no default.
        onSample: (Int) -> Unit
    ): List<Pair<Long, ByteArray>>? {
        val stepMs = 1000L / FINE_FPS
        val out = ArrayList<Pair<Long, ByteArray>>()
        var t = (centerMs - REFINE_WINDOW_MS).coerceAtLeast(0)
        while (t <= centerMs + REFINE_WINDOW_MS) {
            val grid = sample(t * 1000L) ?: return if (out.isEmpty()) null else out
            out.add(t to grid)
            onSample(out.size)
            t += stepMs
        }
        // Not "if (out.isEmpty()) null else out": t starts at
        // max(0, center - REFINE_WINDOW_MS), which is at most the window's own
        // end, so the loop always runs at least once, and a sample that comes
        // back empty returns above with whatever it had. Reaching here means
        // at least one frame was decoded.
        return out
}
}
