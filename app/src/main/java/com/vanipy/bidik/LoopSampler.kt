package com.vanipy.bidik

import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import java.io.Closeable
import java.io.File

/**
 * The decoder half of the loop search: pulling a frame out of a saved clip and
 * reducing it to the luma grid the matcher compares.
 *
 * Split out of LoopAnalyzer so that file is pure matching and can be proven by a
 * JVM test through its injected sampler. This class needs a real decoder, so it is
 * measured on the emulator by ScreenRecordTest and listed in tools/device-only.txt.
 * Nothing here decides anything: it decodes, reduces, and hands back bytes.
 */
internal class LoopSampler : Closeable {
    private val retriever = MediaMetadataRetriever()

    /** Points the retriever at [src]. The caller closes this afterwards. */
    fun open(src: File) {
        retriever.setDataSource(src.absolutePath)
    }

    /** The clip's own duration, or null when the retriever will not say. */
    fun durationMs(): Long? = parseDurationMs(
        retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
    )

    /** The frame nearest [timeUs], reduced to a grid, or null when it will not decode. */
    fun gridAt(timeUs: Long): ByteArray? = sampleGrid(retriever, timeUs)

    override fun close() {
        retriever.release()
    }

    companion object {
    /**
         * Opens [src], runs the loop search over it and closes the decoder again.
         * This is the whole device-side entry point: LoopAnalyzer itself never
         * touches a retriever, so its matching logic can be proven by a JVM test.
         */
        fun analyzeClip(
            src: File,
            maskTopFraction: Float = 0f,
            maskBottomFraction: Float = 0f,
            onProgress: ((sampled: Int, total: Int) -> Unit)? = null,
            onStage: ((stage: String, done: Int, total: Int) -> Unit)? = null,
            shouldStop: (() -> Boolean)? = null,
            budgetMs: Long = Long.MAX_VALUE,
        ): LoopAnalyzer.Analysis {
            val empty = LoopAnalyzer.Analysis(
                LoopFinder.Result(emptyList(), null), 0, 0, false, false
            )
            val sampler = LoopSampler()
        try {
                // A file the decoder will not open (a still image, a
                // truncated recording) is not a loop search: answer empty
                // instead of letting setDataSource take the trim screen
                // down. Run 51529889832 found this with a JPEG, which the
                // emulator's retriever rejects outright.
                try {
                    sampler.open(src)
                } catch (_: Exception) {
                    return empty
                }
                val clipMs = sampler.durationMs() ?: return empty
                return LoopAnalyzer.analyze(
                    sampler = { timeUs -> sampler.gridAt(timeUs) },
                    clipMs = clipMs,
                    maskTopFraction = maskTopFraction,
                    maskBottomFraction = maskBottomFraction,
                    onProgress = onProgress,
                    onStage = onStage,
                    shouldStop = shouldStop,
                    budgetMs = budgetMs,
                )
            } finally {
                sampler.close()
            }
        }


        /**
         * The retriever's duration string as milliseconds, or null when it
         * will not say. Pure on purpose: the retriever half needs an
         * emulator, but "no duration" is a state a caller can be handed by
         * any file it cannot read, and it is proved on a JVM.
         */
        internal fun parseDurationMs(raw: String?): Long? = raw?.toLongOrNull()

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
            val grid = Bitmap.createScaledBitmap(bitmap, LoopAnalyzer.GRID_W, LoopAnalyzer.GRID_H, true)
            if (grid != bitmap) bitmap.recycle()
            val pixels = IntArray(LoopAnalyzer.GRID_W * LoopAnalyzer.GRID_H)
            grid.getPixels(pixels, 0, LoopAnalyzer.GRID_W, 0, 0, LoopAnalyzer.GRID_W, LoopAnalyzer.GRID_H)
            grid.recycle()
            val luma = ByteArray(pixels.size)
            for (i in pixels.indices) {
                val p = pixels[i]
                luma[i] = (((p shr 16 and 0xFF) + (p shr 8 and 0xFF) + (p and 0xFF)) / 3).toByte()
            }
            return luma
        }
    }
}
