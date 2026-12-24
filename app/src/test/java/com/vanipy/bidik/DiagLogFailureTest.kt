package com.vanipy.bidik

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

/**
 * Diagnostics must never break the app.
 *
 * The log is written on whatever thread happens to be doing the work, so a
 * filesystem that refuses - a full disk, a file where the directory should be,
 * a permission the phone has taken back - must leave the caller alone. That
 * swallow had never run: every test's log path was writable.
 */
@RunWith(RobolectricTestRunner::class)
class DiagLogFailureTest {

    private val ctx: Application = ApplicationProvider.getApplicationContext()

    @Test
    fun aLogThatCannotBeWrittenDoesNotBreakTheApp() {
        // The log lives under filesDir/logs; blocking that path blocks every write.
        val dir = File(ctx.filesDir, "logs")
        dir.deleteRecursively()
        // A file where the directory should be: every write under it fails.
        assertTrue("the test needs the log path blocked", dir.createNewFile())

        // Must not throw, and must leave the blocking file alone.
        DiagLog.log(ctx, "dub", "cannot_write", detail = "a line nobody will read")

        assertTrue("the blocking file must still be a file", dir.isFile)
        assertEquals("nothing may be written through it", 0L, dir.length())
    }
}
