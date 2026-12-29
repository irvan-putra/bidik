package com.vanipy.bidik

import java.nio.ByteBuffer
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The black frame and the length the exact trim writes, proved without a device.
 *
 * Mp4ExactTrimmer cannot run here: it needs a real decoder, encoder and muxer. What it keeps in
 * YuvFill is not device code, so it is proved here - including the pixel stride above one that a
 * phone's encoder picks and this host never does, which is the branch a device run would have to
 * reach by luck.
 */
class YuvFillTest {

    private fun plane(size: Int, rowStride: Int, pixelStride: Int) =
        PlaneView(ByteBuffer.allocate(size), rowStride, pixelStride)

    @Test
    fun everyPlaneIsFilledAtItsBlackLevelWhenAPixelIsOneByte() {
        // 4x2: luma is 4x2, each chroma plane is 2x1.
        val luma = plane(8, rowStride = 4, pixelStride = 1)
        val u = plane(2, rowStride = 2, pixelStride = 1)
        val v = plane(2, rowStride = 2, pixelStride = 1)

        fillBlackPlanes(listOf(luma, u, v), width = 4, height = 2)

        for (i in 0 until 8) assertEquals("luma byte $i", 16.toByte(), luma.buffer.get(i))
        for (i in 0 until 2) {
            assertEquals("u byte $i", 128.toByte(), u.buffer.get(i))
            assertEquals("v byte $i", 128.toByte(), v.buffer.get(i))
        }
    }

    @Test
    fun aRowStrideWiderThanTheRowLeavesTheGapAlone() {
        // Six bytes a row for a four pixel row: two bytes of padding per row are not ours to write.
        val luma = plane(12, rowStride = 6, pixelStride = 1)
        val u = plane(2, rowStride = 2, pixelStride = 1)
        val v = plane(2, rowStride = 2, pixelStride = 1)

        fillBlackPlanes(listOf(luma, u, v), width = 4, height = 2)

        for (r in 0 until 2) {
            for (c in 0 until 4) assertEquals("luma row $r col $c", 16.toByte(), luma.buffer.get(r * 6 + c))
            assertEquals("padding row $r", 0.toByte(), luma.buffer.get(r * 6 + 4))
            assertEquals("padding row $r", 0.toByte(), luma.buffer.get(r * 6 + 5))
        }
    }

    @Test
    fun aPixelStrideAboveOneWritesEveryPixelAndSkipsTheBytesBetween() {
        // The shape a phone's encoder reports: two bytes a pixel, so only every second byte is ours.
        val luma = plane(16, rowStride = 8, pixelStride = 2)
        val u = plane(4, rowStride = 4, pixelStride = 2)
        val v = plane(4, rowStride = 4, pixelStride = 2)

        fillBlackPlanes(listOf(luma, u, v), width = 4, height = 2)

        for (r in 0 until 2) {
            for (c in 0 until 4) {
                assertEquals("luma row $r col $c", 16.toByte(), luma.buffer.get(r * 8 + c * 2))
                assertEquals("luma gap row $r col $c", 0.toByte(), luma.buffer.get(r * 8 + c * 2 + 1))
            }
        }
        for (r in 0 until 1) {
            for (c in 0 until 2) {
                assertEquals("u row $r col $c", 128.toByte(), u.buffer.get(r * 4 + c * 2))
                assertEquals("v row $r col $c", 128.toByte(), v.buffer.get(r * 4 + c * 2))
            }
        }
    }

    @Test
    fun theLengthIsTheLastTimestampInMillisecondsOrNothing() {
        assertEquals(1_500L, durationMsOf(1_500_000L))
        assertEquals(0L, durationMsOf(-1L))
    }
}
