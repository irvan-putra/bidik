package com.vanipy.bidik

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The diagnostics export says what it came from, and every line carries a
 * time.
 *
 * He asked for both after a night of guessing which build a log came from:
 * a file that starts straight at the first entry, and a viewer with no
 * clock on the entries.
 */
@RunWith(RobolectricTestRunner::class)
class DiagExportHeaderTest {

    private fun app(): Application = ApplicationProvider.getApplicationContext()

    @Test
    fun theHeaderNamesTheBuildThePhoneAndTheTime() {
        val header = DiagLog.header(app())
        assertTrue("the build must be named: $header", header.contains("bidik " + BuildConfig.VERSION_NAME))
        assertTrue("the version code must be there", header.contains("versionCode " + BuildConfig.VERSION_CODE))
        assertTrue("the phone must be named", header.contains("device: "))
        assertTrue("the android version must be there", header.contains("Android "))
        assertTrue("the export time must be there", header.contains("export taken: "))
        assertTrue("the entry count must be there", header.contains("entries: "))
    }

    @Test
    fun everyViewerLineStartsWithItsOwnTime() {
        DiagLog.log(app(), "dub", "levels", detail = "mic_peak=12 spool_peak=34 frames=56 written=78")
        val tail = DiagLog.tail(app())
        val last = tail.lines().last { it.isNotBlank() }
        assertTrue("a viewer line must start with a clock time: $last", Regex("^\\d\\d:\\d\\d:\\d\\d\\.\\d\\d\\d  ").containsMatchIn(last))
        assertTrue("the entry itself must still be there", last.contains("\"stage\":\"dub\""))
    }

    @Test
    fun theNewLevelDetailIsKeptWhole() {
        DiagLog.log(app(), "dub", "levels", detail = "mic_peak=12 spool_peak=34 frames=56 written=78")
        val tail = DiagLog.tail(app())
        assertTrue(
            "the level line must survive the detail filter: $tail",
            tail.contains("mic_peak=12 spool_peak=34 frames=56 written=78")
        )
    }

    @Test
    fun theExportStartsWithTheHeaderAndTheNameCarriesTheStamp() {
        DiagLog.log(app(), "app", "open")
        val text = DiagLog.exportText(app())
        assertTrue("the export must open with the build", text.startsWith("bidik " + BuildConfig.VERSION_NAME))
        assertTrue("the entries must follow the header", text.contains("\"stage\":\"app\""))
        assertTrue(
            "the file name stamp must look like a time: " + DiagLog.stamp(),
            Regex("^\\d{4}-\\d{2}-\\d{2}-\\d{4}$").matches(DiagLog.stamp())
        )
    }
}
