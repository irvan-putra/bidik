package com.vanipy.bidik

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

/**
 * The reading side of the log: the viewer's tail, the export's header and
 * full text, and the clock each entry is led by.
 *
 * None of it had a test. The "no diagnostics yet" sentence, the retained
 * previous generation, the directory the log creates for itself and the
 * timestamp-to-clock conversion were all written blind, which the coverage
 * report showed as one open arm per line across this file.
 */
@RunWith(RobolectricTestRunner::class)
class DiagLogReadingTest {

    private fun app() = ApplicationProvider.getApplicationContext<android.app.Application>()

    private fun logs(c: Context) = File(c.filesDir, "logs")

    @Test
    fun tailSaysThereIsNothingYetBeforeAnythingIsWritten() {
        val c = app()
        logs(c).deleteRecursively()
        assertEquals("(no diagnostics yet)", DiagLog.tail(c))
    }

    @Test
    fun tailLeadsEveryEntryWithItsOwnClock() {
        val c = app()
        logs(c).deleteRecursively()
        DiagLog.log(c, "capture", "started")
        val shown = DiagLog.tail(c)
        assertTrue(shown, Regex("""^\d{2}:\d{2}:\d{2}\.\d{3}  \{.*}$""").matches(shown))
        assertTrue(shown, shown.contains("\"event\":\"started\""))
    }

    @Test
    fun anEntryWithNoTimestampIsShownAsItIs() {
        assertEquals("""{"stage":"capture"}""", DiagLog.timedLine("""{"stage":"capture"}"""))
    }

    /** An unreadable stamp is echoed as written rather than dropped: the
     *  reader still needs to know the entry carried one. */
    @Test
    fun anEntryWithAnUnreadableTimestampKeepsItsStampAsWritten() {
        assertEquals(
            """last tuesday  {"ts":"last tuesday"}""",
            DiagLog.timedLine("""{"ts":"last tuesday"}""")
        )
    }

    @Test
    fun aBlankLineStaysBlank() {
        assertEquals("", DiagLog.timedLine("   "))
    }

    @Test
    fun fullTextKeepsTheRetainedGenerationAheadOfTheCurrentOne() {
        val c = app()
        val dir = logs(c)
        dir.deleteRecursively()
        dir.mkdirs()
        File(dir, "events-prev.log").writeText("old-1\nold-2\n")
        File(dir, "events.log").writeText("new-1\n")
        assertEquals("old-1\nold-2\nnew-1\n", DiagLog.fullText(c))
    }

    @Test
    fun fullTextWithNoFilesIsTheNothingYetSentence() {
        val c = app()
        logs(c).deleteRecursively()
        assertEquals("(no diagnostics yet)", DiagLog.fullText(c))
    }

    @Test
    fun theHeaderCountsEveryEntryItExportsAndSkipsBlankLines() {
        val c = app()
        val dir = logs(c)
        dir.deleteRecursively()
        dir.mkdirs()
        File(dir, "events-prev.log").writeText("old-1\n\n")
        File(dir, "events.log").writeText("new-1\nnew-2\n")
        assertEquals("entries: 3", DiagLog.header(c).lines().last())
    }

    @Test
    fun aLogPastTheCapRotatesToTheRetainedGeneration() {
        val c = app()
        val dir = logs(c)
        dir.deleteRecursively()
        dir.mkdirs()
        val cur = File(dir, "events.log")
        cur.writeText("x".repeat(512 * 1024 + 1))
        DiagLog.appendLine(cur, "next")
        assertTrue(File(dir, "events-prev.log").exists())
        assertEquals("next\n", cur.readText())
    }

    @Test
    fun appendLineWritesEvenWhenTheFileNamesNoDirectory() {
        val bare = File("bidik-diaglog-no-parent.log")
        try {
            bare.delete()
            DiagLog.appendLine(bare, """{"stage":"capture","event":"started"}""")
            assertEquals("""{"stage":"capture","event":"started"}""" + "\n", bare.readText())
        } finally {
            bare.delete()
        }
    }
}
