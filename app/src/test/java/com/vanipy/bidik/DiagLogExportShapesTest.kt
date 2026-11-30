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
}
