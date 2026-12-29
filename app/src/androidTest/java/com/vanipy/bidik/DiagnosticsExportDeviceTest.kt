package com.vanipy.bidik

import android.content.Context
import androidx.core.content.FileProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The diagnostics export on a real phone: the log written to the cache, and
 * that same file actually readable back through the app's own provider.
 *
 * A unit test can build the export and the intent around it, but only a device
 * resolves the provider's roots for real - so only a device can say that the
 * file the app offers to another app can be opened by that app. This writes a
 * log line, runs the screen's own export, and reads the newest export back
 * through the content resolver.
 *
 * Written without an emulator to hand: the CI emulator job is what proves it.
 */
@RunWith(AndroidJUnit4::class)
class DiagnosticsExportDeviceTest {

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun theExportedLogCanBeReadBackThroughTheAppsProvider() {
        // The marker goes in the event, not the detail: a detail is written
        // through DiagLog's allowlist, which keeps known shapes and replaces
        // anything else with "[details omitted]" so user text cannot ride out
        // in an export. An event name is a constant the code writes, so it
        // survives as it is.
        DiagLog.log(context, "capture", "device_export_test", detail = "category=io_error")
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { it.shareDiagnostics() }
        }

        val dir = File(context.cacheDir, "diagnostics").apply { mkdirs() }
        val export = dir.listFiles()?.maxByOrNull { it.lastModified() }
        assertTrue("the export wrote no file", export != null && export.length() > 0)

        val uri = FileProvider.getUriForFile(context, "com.vanipy.bidik.fileprovider", export!!)
        assertTrue("the export must be offered as a content URI: $uri", uri.scheme == "content")

        val text = context.contentResolver.openInputStream(uri)?.use {
            it.readBytes().decodeToString()
        }
        assertTrue("the export could not be read back through the provider", text != null)
        assertTrue(
            "the export must open with the build it came from: ${text!!.take(40)}",
            text.startsWith("bidik " + BuildConfig.VERSION_NAME)
        )
        assertTrue(
            "the export must carry the line this test wrote",
            text.contains("device_export_test")
        )
        assertTrue(
            "a detail the allowlist knows must survive the export: ${text.takeLast(200)}",
            text.contains("category=io_error")
        )
    }
}
