package com.vanipy.bidik

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The sync rules of a dub, without a phone: where recorded audio lands on
 * the video's timeline, when the running cursor is pulled back to the
 * player, and how the last chunk is trimmed at the end of the picture.
 *
 * This is the part that decides whether a dub is in sync, so it is
 * checked directly rather than inferred from a rendered screen.
 */
class DubTimelineTest {

    @Test
    fun aPositionOnTheTimelineHasAStableByteOffset() {
        assertEquals(0L, DubTimeline.byteOffset(0))
        // 1 s of 44.1 kHz mono 16-bit is 88,200 bytes.
        assertEquals(88_200L, DubTimeline.byteOffset(1_000))
        assertEquals(16_000L, DubTimeline.byteOffset(500))
        assertEquals(882_000L, DubTimeline.byteOffset(10_000))
    }

    @Test
    fun aNegativePositionIsTheStartOfTheFile() {
        assertEquals(0L, DubTimeline.byteOffset(-250))
    }

    @Test
    fun theOffsetAndThePositionAreInverses() {
        assertEquals(1_000L, DubTimeline.positionMsFor(88_200))
        assertEquals(10_000L, DubTimeline.positionMsFor(882_000))
        assertEquals(0L, DubTimeline.positionMsFor(-4_000))
    }

    @Test
    fun framesAndMillisecondsConvertBothWays() {
        assertEquals(16_000L, DubTimeline.framesForMs(1_000))
        assertEquals(1_000L, DubTimeline.msForFrames(16_000))
    }

    @Test
    fun theCursorKeepsSubMillisecondPrecisionAcrossChunks() {
        // 44 chunks of 1024 frames is 45,056 frames = 1.0217 s. Rounding
        // each chunk to whole milliseconds would lose 0.2 ms a chunk,
        // about 8 ms a minute, and the dub would drift late.
        val cursor = DubCursor()
        repeat(44) { cursor.advance(1_024) }
        assertEquals(1_021L, cursor.positionMs)
        assertEquals(0, cursor.resyncs)
        assertTrue(
            "byte offset must follow the frame count, not the rounded ms",
            cursor.byteOffset > DubTimeline.byteOffset(1_021)
        )
    }

    @Test
    fun smallDriftIsReadJitterAndIsLeftAlone() {
        val cursor = DubCursor()
        cursor.anchor(1_000)
        assertFalse("100 ms is ordinary read jitter", cursor.resync(1_100))
        assertEquals(1_000L, cursor.positionMs)
        assertEquals(0, cursor.resyncs)
    }

    @Test
    fun aSeekSnapsTheCursorToThePlayer() {
        val cursor = DubCursor()
        cursor.anchor(1_000)
        assertTrue("a jump to 8 s is a seek, not jitter", cursor.resync(8_000))
        assertEquals(8_000L, cursor.positionMs)
        assertEquals(1, cursor.resyncs)
    }

    @Test
    fun aStalledPictureSnapsTheCursorBack() {
        val cursor = DubCursor()
        cursor.anchor(0)
        repeat(200) { cursor.advance(1_024) } // about 4.6 s of audio
        assertTrue(cursor.resync(0))
        assertEquals(0L, cursor.positionMs)
    }

    @Test
    fun aNegativePlayerPositionSnapsToTheStart() {
        val cursor = DubCursor()
        cursor.anchor(5_000)
        assertTrue(cursor.resync(-20))
        assertEquals(0L, cursor.positionMs)
    }

    @Test
    fun theLastChunkIsTrimmedAtTheEndOfThePicture() {
        assertEquals(1_024, DubTimeline.framesFitting(0, 1_024, 20_000))
        // 10 ms of picture left: 441 frames of 44.1 kHz, not a full chunk.
        assertEquals(441, DubTimeline.framesFitting(19_990, 1_024, 20_000))
        assertEquals(0, DubTimeline.framesFitting(20_000, 1_024, 20_000))
        assertEquals(0, DubTimeline.framesFitting(25_000, 1_024, 20_000))
    }

    @Test
    fun everySpoolOffsetLandsOnTheFrameGrid() {
        // 16-bit samples cannot start on an odd byte. 46 ms used to come
        // out as 4,057 bytes, which put that chunk half a sample out of
        // step with its neighbours and turned it into noise.
        for (ms in 0L..2_000L) {
            val offset = DubTimeline.byteOffset(ms)
            assertEquals(
                "offset for $ms ms must be a whole number of frames",
                0L,
                offset % (DubTimeline.CHANNELS * DubTimeline.BYTES_PER_SAMPLE).toLong()
            )
        }
        assertEquals(4_056L, DubTimeline.byteOffset(46))
        assertEquals(2_028L, DubTimeline.byteOffset(23))
    }

    @Test
    fun consecutiveChunksAreContiguousAndNeverOverlap() {
        val cursor = DubCursor()
        cursor.anchor(0)
        var previous = cursor.byteOffset
        assertEquals(0L, previous)
        repeat(60) {
            cursor.advance(1_024)
            val now = cursor.byteOffset
            assertEquals(
                "a 1,024-frame chunk must advance the spool by exactly its own size",
                1_024L * DubTimeline.CHANNELS * DubTimeline.BYTES_PER_SAMPLE,
                now - previous
            )
            previous = now
        }
    }

    @Test
    fun theClockShowsMinutesAndSeconds() {
        assertEquals("0:00", DubTimeline.clock(0))
        assertEquals("0:07", DubTimeline.clock(7_400))
        assertEquals("1:05", DubTimeline.clock(65_000))
        assertEquals("0:00", DubTimeline.clock(-500))
    }

    @Test
    fun theTimeLabelFollowsThePlayer() {
        assertEquals("0:07 / 0:14", DubTimeline.label(7_000, 14_000))
        assertEquals("0:00 / 0:14", DubTimeline.label(0, 14_000))
        assertEquals("0:13 / 0:14", DubTimeline.label(13_900, 14_000))
    }

    @Test
    fun anUnknownLengthKeepsTheWholeChunk() {
        assertEquals(1_024, DubTimeline.framesFitting(19_000, 1_024, 0))
    }
}
