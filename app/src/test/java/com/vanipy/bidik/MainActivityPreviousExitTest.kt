package com.vanipy.bidik

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * What the home screen records about the process that ended before it.
 *
 * A process the system kills cannot write its own last words, so the next open
 * does it: a marker left behind by an MP4 export means that export was cut off,
 * and from Android 11 the system's own exit reason is read and logged too. The
 * marker arm had never run - no test ever left a marker behind - and neither
 * had the arm for a phone too old to have exit reasons at all.
 */
@RunWith(RobolectricTestRunner::class)
class MainActivityPreviousExitTest {

    private fun app(): Application = ApplicationProvider.getApplicationContext()

    @Test
    fun anExportCutOffByTheProcessEndingIsRecordedOnTheNextOpen() {
        val marker = File(app().cacheDir, MainActivity.EXPORT_MARKER)
        marker.parentFile?.mkdirs()
        marker.writeText("running")

        Robolectric.buildActivity(MainActivity::class.java).setup().get()

        assertFalse("the marker must be cleared once it has been read", marker.exists())
        assertTrue(
            "an interrupted export must be in the log: ${DiagLog.tail(app())}",
            DiagLog.tail(app()).contains("interrupted")
        )
    }

    @Test
    @Config(sdk = [28])
    fun anOldPhoneSkipsTheExitReasonLookupAndStillOpens() {
        val marker = File(app().cacheDir, MainActivity.EXPORT_MARKER)
        marker.parentFile?.mkdirs()
        marker.writeText("running")

        Robolectric.buildActivity(MainActivity::class.java).setup().get()

        assertFalse("the marker must be cleared on every version", marker.exists())
    }
}
