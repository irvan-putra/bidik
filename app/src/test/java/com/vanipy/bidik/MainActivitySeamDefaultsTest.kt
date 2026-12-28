package com.vanipy.bidik

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import java.io.File

/**
 * What each seam is wired to before a test replaces it.
 *
 * The seams exist so a JVM can drive this screen, which makes their defaults
 * part of the screen's behaviour rather than test scaffolding: the sound work
 * must not start on the UI thread, the preview must reach the real decoder, and
 * the share path must have a provider behind it.
 */
@RunWith(RobolectricTestRunner::class)
class MainActivitySeamDefaultsTest {

    private fun activity(): MainActivity =
        Robolectric.buildActivity(MainActivity::class.java).setup().get()

    private fun notARecording(name: String = "notes.txt"): File {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val dir = File(app.filesDir, "recordings").apply { mkdirs() }
        return File(dir, name).apply { writeText("this is not a video") }
    }

    @Test
    fun theSoundWorkStartsOffTheUiThread() {
        assertSame(
            "the sound work must default to a background dispatcher",
            Dispatchers.Default,
            activity().workDispatcher
        )
    }

    @Test(timeout = 20_000)
    fun thePreviewSeamReachesTheRealDecoder() {
        assertNull(
            "the preview seam did not reach a decoder that refuses a text file",
            activity().previewFrame(notARecording(), 0L, 64)
        )
    }

    @Test
    fun theShareSeamHasAProviderBehindIt() {
        assertNotNull("the share path had no provider behind its seam", activity().fileUri)
    }
}
