package com.vanipy.bidik

import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * The scratch file a dub is recorded into: audio written where the
 * picture was when it was spoken, silence everywhere else, and the newer
 * take winning where a stretch is recorded twice.
 *
 * Plain files on disk, so this is the real write-and-read-back
 * behaviour, not a stand-in for it.
 */
class DubSpoolTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private fun spool(): DubSpool = DubSpool(File(tmp.root, "dub.pcm"))

    private fun chunk(size: Int, from: Int = 0): ShortArray =
        ShortArray(size) { (from + it).toShort() }

    @Test
    fun audioWrittenAtAPositionReadsBackAtThatPosition() {
        val spool = spool()
        val take = chunk(100, from = 7)
        assertEquals(100, spool.writeAt(1_000, take, 100))
        assertEquals(100L, spool.frames)
        assertEquals(32_000L + 200L, spool.lengthBytes)

        val before = ShortArray(100) { 1 }
        spool.readAt(0, before, 100)
        assertTrue("nothing was recorded at the start", before.all { it == 0.toShort() })

        val at = ShortArray(100)
        spool.readAt(1_000, at, 100)
        assertEquals(take.toList(), at.toList())
        spool.delete()
    }

    @Test
    fun aGapBetweenTwoTakesReadsAsSilence() {
        val spool = spool()
        spool.writeAt(0, chunk(50, from = 100), 50)
        spool.writeAt(2_000, chunk(50, from = 900), 50)

        val gap = ShortArray(50)
        spool.readAt(1_000, gap, 50)
        assertTrue("the stretch between the takes is silent", gap.all { it == 0.toShort() })

        val second = ShortArray(50)
        spool.readAt(2_000, second, 50)
        assertEquals(900.toShort(), second[0])
        spool.delete()
    }

    @Test
    fun recordingOverAStretchReplacesIt() {
        val spool = spool()
        spool.writeAt(1_000, chunk(100, from = 1), 100)
        spool.writeAt(1_000, chunk(100, from = 500), 100)

        val out = ShortArray(100)
        spool.readAt(1_000, out, 100)
        assertEquals(500.toShort(), out[0])
        assertEquals("the take is replaced, not appended", 32_000L + 200L, spool.lengthBytes)
        spool.delete()
    }

    @Test
    fun readingPastTheEndGivesSilenceRatherThanAnError() {
        val spool = spool()
        spool.writeAt(0, chunk(20), 20)
        val out = ShortArray(64) { 3 }
        assertEquals(64, spool.readAt(60_000, out, 64))
        assertTrue(out.all { it == 0.toShort() })
        spool.delete()
    }

    @Test
    fun theLengthIsTheTimelineTheDubCovers() {
        val spool = spool()
        spool.writeAt(19_000, chunk(441, from = 1), 441)
        // 19 s of picture, plus 441 frames of 16 kHz audio: 27 ms more.
        assertEquals(19_027L, spool.durationMs)
        spool.delete()
    }

    @Test
    fun aClosedSpoolTakesNothingMore() {
        val spool = spool()
        spool.close()
        assertTrue(spool.closed)
        assertEquals(0, spool.writeAt(0, chunk(10), 10))
        spool.delete()
    }

    @Test
    fun aScratchFileIsMadeForEachDub() {
        val dir = File(tmp.root, "cache")
        val first = DubSpool.newFile(dir)
        val second = DubSpool.newFile(dir)
        assertTrue("scratch dir must exist", dir.isDirectory)
        assertTrue(first.absolutePath != second.absolutePath)
        assertTrue(first.name.startsWith("dub-"))
        assertTrue(first.name.endsWith(".pcm"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun aWriteLargerThanTheBufferIsRefused() {
        // A chunk that claims more frames than the array holds would read past
        // the end of the caller's memory, so it is refused before any write.
        spool().writeAtBytes(0, ShortArray(4), frames = 64)
    }

    @Test(expected = IllegalArgumentException::class)
    fun aReadLargerThanTheBufferIsRefused() {
        spool().read(0, ShortArray(4), frames = 64)
    }

    @Test
    fun anEmptyChunkChangesNothing() {
        val spool = spool()

        assertEquals(0, spool.writeAtBytes(0, ShortArray(4), frames = 0))
        assertEquals(0, spool.read(0, ShortArray(4), frames = 0))
        assertEquals(0L, spool.lengthBytes)
        assertEquals(0L, spool.frames)
    }

    @Test
    fun readingAClosedSpoolGivesSilenceRatherThanAnError() {
        val spool = spool()
        spool.writeAtBytes(0, chunk(8), 8)
        spool.close()

        val pcm = ShortArray(2) { 7 }
        assertEquals(2, spool.read(0, pcm, frames = 2))
        assertTrue("a closed spool read back stale samples: ${pcm.toList()}", pcm.all { it == 0.toShort() })
    }

    @Test
    fun aFlushLeavesTheAudioReadable() {
        val spool = spool()
        spool.writeAtBytes(0, chunk(8), 8)

        spool.flush()

        val pcm = ShortArray(8)
        assertEquals(8, spool.read(0, pcm, frames = 8))
        assertEquals(chunk(8).toList(), pcm.toList())
    }

    /** A scratch file whose close fails, the way a full or dying filesystem would. */
    private class UnclosableRaf(file: File) : java.io.RandomAccessFile(file, "rw") {
        override fun close() {
            throw java.io.IOException("the filesystem refused the close")
        }
    }

    @Test
    fun aSyncThatFailsIsSwallowed() {
        lateinit var handle: java.io.RandomAccessFile
        val spool = DubSpool(File(tmp.root, "sync.pcm"), open = { f ->
            java.io.RandomAccessFile(f, "rw").also { handle = it }
        })
        spool.writeAtBytes(0, chunk(8), 8)
        // The handle goes away underneath the spool: flushing must not throw,
        // the data is already in the file.
        handle.close()

        spool.flush()

        assertFalse(spool.closed)
    }

    @Test
    fun aCloseThatFailsStillMarksTheSpoolClosed() {
        val spool = DubSpool(File(tmp.root, "close.pcm"), open = { UnclosableRaf(it) })
        spool.writeAtBytes(0, chunk(8), 8)

        spool.close()

        assertTrue("a failed close left the spool open", spool.closed)
    }

    @Test
    fun aSpoolBuiltFromJustAFileUsesTheDefaultShape() {
        val spool = DubSpool(File(tmp.root, "defaults.pcm"))
        assertEquals(DubTimeline.SAMPLE_RATE, spool.sampleRate)
        assertEquals(DubTimeline.CHANNELS, spool.channels)
        spool.close()
    }

    @Test
    fun aWriteThatDoesNotFitTheBufferIsRefused() {
        val spool = spool()
        try {
            spool.writeAt(0, chunk(4), 100)
            fail("a chunk larger than the buffer must be refused")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message.orEmpty().contains("does not fit"))
        }
        spool.close()
    }

    @Test
    fun aReadThatDoesNotFitTheBufferIsRefused() {
        val spool = spool()
        try {
            spool.readAt(0, chunk(4), 100)
            fail("a chunk larger than the buffer must be refused")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message.orEmpty().contains("does not fit"))
        }
        spool.close()
    }

    @Test
    fun flushingAfterCloseHasNothingLeftToSync() {
        val spool = spool()
        spool.writeAt(0, chunk(10), 10)
        spool.close()
        spool.flush()
    }

    @Test
    fun flushingWhileOpenSyncsTheHandle() {
        val spool = spool()
        spool.writeAt(0, chunk(10), 10)
        spool.flush()
        spool.close()
    }

    @Test
    fun aNegativeFrameCountIsRefusedOnWriteAndRead() {
        val spool = spool()
        try {
            spool.writeAt(0, chunk(10), -1)
            fail("a negative chunk must be refused")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message.orEmpty().contains("does not fit"))
        }
        try {
            spool.readAt(0, chunk(10), -1)
            fail("a negative chunk must be refused")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message.orEmpty().contains("does not fit"))
        }
        spool.close()
    }
}
