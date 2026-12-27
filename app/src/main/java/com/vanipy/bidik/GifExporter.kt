package com.vanipy.bidik

import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream

/**
 * Exports a span of a saved recording to a looping GIF.
 *
 * The source MP4 is never modified. Frames are decoded at [fps],
 * scaled so the width is at most [maxWidth] px, mapped onto the shared
 * 216-colour palette with dithering, and written with the infinite-loop
 * marker. The result lands next to the recordings (app-private files
 * dir) and leaves the phone only through the same manual share action
 * as a video.
 * Long spans are allowed; the Cancel export button is the guard, and
 * the trim dialog warns when a picked span does not loop.
 */
object GifExporter {
    /**
     * The home screen's seam default for the GIF export, including the frame decoder it
     * hands in - both are device calls, so the default lives where they do.
     */
    internal val defaultExport: (File, Long, Long, File, ExportProgress, () -> Boolean) -> Outcome =
        { file, startMs, endMs, partial, progress, shouldStop ->
            export(
                file, startMs, endMs, partial,
                progress = progress,
                decodeFrameAt = { timeUs ->
                    FrameDecoder.frameAt(
                        file.absolutePath, timeUs,
                        DEFAULT_MAX_WIDTH,
                        FrameDecoder.PRIORITY_EXPORT
                    )
                },
                shouldStop = shouldStop
            )
        }


    const val DEFAULT_FPS = 10
    const val DEFAULT_MAX_WIDTH = 480

    class Outcome(
        val frames: Int,
        val width: Int,
        val height: Int,
        val bytes: Long,
        val durationMs: Long
    )

    /**
     * [decodeFrameAt], when given, supplies each decoded frame (at the
     *  app's shared [FrameDecoder] gate, by the caller) instead of a
     *  private retriever: two live decoder sessions break each other on
     *  phones with hardware-only codecs (the 0.1.11 phone bug).
     */
    fun export(
        src: File,
        startMs: Long,
        endMs: Long,
        dst: File,
        fps: Int = DEFAULT_FPS,
        maxWidth: Int = DEFAULT_MAX_WIDTH,
        onProgress: ((done: Int, total: Int) -> Unit)? = null,
        decodeFrameAt: ((timeUs: Long) -> Bitmap?)? = null,
        shouldStop: (() -> Boolean)? = null,
        progress: ExportProgress? = null
    ): Outcome {
        require(startMs >= 0) { "start must be 0s or later" }
        require(endMs > startMs) { "end must be after start" }
        val retriever = if (decodeFrameAt == null) MediaMetadataRetriever() else null
        try {
            val videoMs = if (retriever != null) {
                retriever.setDataSource(src.absolutePath)
                retriever
                    .extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
                    ?: throw IllegalArgumentException("could not read the recording's duration")
            } else {
                val d = FrameDecoder.durationMs(src.absolutePath)
                if (d <= 0) {
                    throw IllegalArgumentException("could not read the recording's duration")
                }
                d
            }
            require(startMs < videoMs) { "start is past the end of the recording" }
            val stopMs = minOf(endMs, videoMs)
            val stepMs = 1000L / fps
            val total = (((stopMs - startMs) + stepMs - 1) / stepMs).toInt()
            progress?.plan(listOf("decoding and drawing GIF frames", "writing the file"))
            progress?.advance()
            // Frames stream straight to the file: memory stays flat no
            // matter how long the span is (a list of every mapped frame
            // is what let a long export grow until the process died).
            dst.parentFile?.mkdirs()
            var outW = 0
            var outH = 0
            var t = startMs
            var done = 0
            BufferedOutputStream(FileOutputStream(dst)).use { stream ->
                var writer: GifEncoder.Writer? = null
                while (t < stopMs) {
                    if (shouldStop?.invoke() == true) {
                        throw java.util.concurrent.CancellationException("export cancelled")
                    }
                    val bitmap = if (decodeFrameAt != null) {
                        decodeFrameAt(t * 1000L)
                    } else {
                        retriever!!.getFrameAtTime(t * 1000L, MediaMetadataRetriever.OPTION_CLOSEST)
                    } ?: throw IllegalStateException("could not decode a frame at ${t}ms")
                    val scaled = if (bitmap.width > maxWidth) {
                        val h = bitmap.height.toLong() * maxWidth / bitmap.width
                        Bitmap.createScaledBitmap(bitmap, maxWidth, h.toInt().coerceAtLeast(1), true)
                    } else {
                        bitmap
                    }
                    if (writer == null) {
                        outW = scaled.width
                        outH = scaled.height
                        writer = GifEncoder.Writer(
                            stream, outW, outH,
                            delayCs = (100 / fps).coerceAtLeast(1), loop = true
                        )
                    }
                    val pixels = IntArray(scaled.width * scaled.height)
                    scaled.getPixels(pixels, 0, scaled.width, 0, 0, scaled.width, scaled.height)
                    writer!!.writeFrame(
                        GifEncoder.mapToPalette(pixels, scaled.width, scaled.height)
                    )
                    if (scaled != bitmap) scaled.recycle()
                    bitmap.recycle()
                    done++
                    onProgress?.invoke(done, total)
                    progress?.frames(done.toLong(), total.toLong())
                    t += stepMs
                }
                require(writer != null) { "no frames decoded in the chosen span" }
                progress?.advance()
                writer!!.finish()
            }
            return Outcome(done, outW, outH, dst.length(), stopMs - startMs)
        } finally {
            retriever?.release()
        }
    }
}
