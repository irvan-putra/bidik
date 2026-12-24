package com.vanipy.bidik

import android.graphics.Bitmap
import java.io.File

/** Recording-backed source. Every decode goes through [FrameDecoder],
 *  the app-wide single-session decoder gate: two live decoder sessions
 *  break each other on phones with hardware-only codecs (the 0.1.11
 *  phone bug, invisible to software-codec tests). [priority] decides
 *  where this source's requests land in the gate's queue. OPTION_CLOSEST
 *  inside the gate is on purpose: the default returns only sync frames
 *  (1/s keyframes in bidik recordings), which would make every thumbnail
 *  between keyframes a duplicate and the endpoint frames wrong. */
class RetrieverFrameSource(
    file: File,
    private val priority: Int = FrameDecoder.PRIORITY_STRIP
) : FrameSource {
    private val path = file.absolutePath

    override fun durationMs(): Long = FrameDecoder.durationMs(path)

    override fun frameAt(timeUs: Long, maxWidthPx: Int): Bitmap? =
        FrameDecoder.frameAt(path, timeUs, maxWidthPx, priority)

    override fun close() {
        FrameDecoder.closeIfOpen(path)
    }
}
