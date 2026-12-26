package com.vanipy.bidik

import android.content.Context
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The real content URI a recording is shared as.
 *
 * The seam exists because a JVM's provider has no root that matches its data
 * directory - Robolectric refuses the file outright - so the default is only
 * exercised on a device, where the app's own provider resolves its own roots.
 *
 * Written but not yet run: there is no emulator on the machine that wrote it, so
 * this is proven by the CI emulator job and by nothing else yet.
 */
@RunWith(AndroidJUnit4::class)
class MainActivityFileUriDeviceTest {

    @Test
    fun aRecordingIsHandedOutAsAContentUri() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        // The file has to live under one of the provider's roots - files/recordings, or the
        // cache's diagnostics folder - or FileProvider refuses it before the seam is reached.
        // This is the directory the app writes its own recordings into.
        val dir = RecordingStore.dir(context).apply { mkdirs() }
        val file = File(dir, "device-clip.mp4").apply { writeBytes(ByteArray(16)) }
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val uri = activity.fileUri(file)
                assertEquals("content", uri.scheme)
                assertEquals("com.vanipy.bidik.fileprovider", uri.authority)
                assertEquals(file.name, uri.lastPathSegment)
            }
        }
        file.delete()
    }
}
