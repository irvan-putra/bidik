package com.vanipy.bidik

import java.nio.ByteBuffer

/**
 * The black frame the exact trim writes, and the length it reports, kept where a JVM test can
 * prove them.
 *
 * Mp4ExactTrimmer needs a real MediaCodec and an android.media.Image, so it is measured on a device
 * and only there. Filling a YUV plane is plain buffer arithmetic once the plane's strides are known,
 * and a length in microseconds is a division, so both live here where a unit test proves every
 * stride case in seconds - including the pixel stride above one that a phone's encoder picks and a
 * host never does.
 */
internal class PlaneView(val buffer: ByteBuffer, val rowStride: Int, val pixelStride: Int)

/** Fills a YUV420 image's three planes with black: 16 luma, 128 chroma. */
internal fun fillBlackPlanes(planes: List<PlaneView>, width: Int, height: Int) {
    for (plane in 0 until 3) {
        val w = if (plane == 0) width else width / 2
        val h = if (plane == 0) height else height / 2
        val value = if (plane == 0) 16.toByte() else 128.toByte()
        val p = planes[plane]
        val buf = p.buffer.duplicate()
        val row = ByteArray(w) { value }
        if (p.pixelStride == 1) {
            for (r in 0 until h) {
                buf.position(r * p.rowStride)
                buf.put(row)
            }
        } else {
            for (r in 0 until h) {
                var idx = r * p.rowStride
                for (c in 0 until w) {
                    buf.put(idx, value)
                    idx += p.pixelStride
                }
            }
        }
    }
}

/** The trimmed clip's length from the last video timestamp, or 0 when nothing was written. */
internal fun durationMsOf(lastVideoUs: Long): Long =
    if (lastVideoUs >= 0) lastVideoUs / 1000L else 0L
