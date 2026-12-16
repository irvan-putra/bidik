package com.vanipy.bidik

import org.junit.Assert.assertEquals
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
        // 19 s + 10 ms of audio written: the dub covers that much picture.
        assertEquals(19_010L, spool.durationMs)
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
}
