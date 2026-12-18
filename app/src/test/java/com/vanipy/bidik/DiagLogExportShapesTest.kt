package com.vanipy.bidik

import org.junit.Assert.assertEquals
import org.junit.Test

/** The export checkpoint and exit-reason lines must survive the
 *  diagnostics allowlist (content-free shapes only). */
class DiagLogExportShapesTest {
    @Test
    fun checkpointAndExitShapesAreKept() {
        assertEquals("frame=120 of 228 heap=96 of 256", DiagLog.sanitize("frame=120 of 228 heap=96 of 256"))
        assertEquals("exit=low_memory importance=400", DiagLog.sanitize("exit=low_memory importance=400"))
        assertEquals("[details omitted]", DiagLog.sanitize("exit=low_memory /sdcard/secret.mp4"))
    }

    /** The lines a take writes about the source it chose and any switch it
     *  made: without these the export says a take was silent and not why. */
    @Test
    fun sourceChoiceAndSwitchShapesAreKept() {
        assertEquals(
            "source=mic(1) reason=spoken(766)",
            DiagLog.sanitize("source=mic(1) reason=spoken(766)")
        )
        assertEquals(
            "source=camcorder(5) reason=meter(21)",
            DiagLog.sanitize("source=camcorder(5) reason=meter(21)")
        )
        assertEquals(
            "from=mic(1) to=camcorder(5) silent_peak=77 answered=766",
            DiagLog.sanitize("from=mic(1) to=camcorder(5) silent_peak=77 answered=766")
        )
        assertEquals(
            "from=camcorder(5) to=mic(1) silent_peak=77 answered=31",
            DiagLog.sanitize("from=camcorder(5) to=mic(1) silent_peak=77 answered=31")
        )
        assertEquals("mic_peak=77", DiagLog.sanitize("mic_peak=77"))
        // Free text still never reaches the export.
        assertEquals(
            "[details omitted]",
            DiagLog.sanitize("from=mic(1) to=camcorder(5) silent_peak=77 answered=766 name=his bedroom")
        )
    }
}
