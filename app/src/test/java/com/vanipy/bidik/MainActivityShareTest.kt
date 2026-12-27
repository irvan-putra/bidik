package com.vanipy.bidik

import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.io.File

/**
 * What the home screen hands to another app: a share carries the recording as
 * a content URI from our own FileProvider with a read grant, a preview opens
 * the phone's viewer instead of sharing, and the kind of file decides the type
 * the other app is told about.
 */
@RunWith(RobolectricTestRunner::class)
class MainActivityShareTest {

    private fun screen(): MainActivity =
        Robolectric.buildActivity(MainActivity::class.java).setup().get().apply {
            fileUri = { file -> Uri.parse("content://com.vanipy.bidik.fileprovider/recordings/" + file.name) }
        }

    private fun recording(name: String): File {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val dir = File(app.filesDir, "recordings").apply { mkdirs() }
        return File(dir, name).apply { writeBytes(byteArrayOf(1, 2, 3, 4)) }
    }

    @Suppress("DEPRECATION")
    private fun chooserTarget(intent: Intent?): Intent {
        assertNotNull("nothing was started", intent)
        assertEquals("the recording was not offered through a chooser",
            Intent.ACTION_CHOOSER, intent!!.action)
        val target = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
        assertNotNull("the chooser carried no target", target)
        return target!!
    }

    @Suppress("DEPRECATION")
    private fun streamOf(intent: Intent): Uri {
        val uri = intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM) ?: intent.data
        assertNotNull("the intent carried no recording", uri)
        assertTrue("the recording was shared as a path, not a content uri: $uri",
            uri.toString().startsWith("content://com.vanipy.bidik.fileprovider"))
        assertTrue("the share carried no read grant",
            intent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
        return uri!!
    }

    @Test
    fun theDiagnosticsShareUsesTheSameUriSeamAsARecording() {
        val activity = screen()

        activity.shareDiagnostics()

        val target = chooserTarget(shadowOf(activity).nextStartedActivity)
        assertEquals("text/plain", target.type)
        val uri = streamOf(target)
        assertTrue(
            "the diagnostics export did not go through the fileUri seam: $uri",
            uri.path!!.startsWith("/recordings/bidik-diagnostics-")
        )
    }

    @Test
    fun aShareOfItsOwnRecordingGoesThroughItsOwnProvider() {
        // No fileUri override here: this is the default the app ships with, and
        // the paths it is allowed to map are the ones in file_paths.xml.
        val activity = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        val file = recording("plain.m4a")

        activity.shareRecording(file)

        val target = chooserTarget(shadowOf(activity).nextStartedActivity)
        val uri = streamOf(target)
        assertTrue("the provider did not map the recording: $uri",
            uri.toString().startsWith("content://com.vanipy.bidik.fileprovider/recordings/"))
    }

    @Test
    fun aGifIsSharedAsAGif() {
        val activity = screen()
        val file = recording("clip.gif")

        activity.shareRecording(file)

        val target = chooserTarget(shadowOf(activity).nextStartedActivity)
        assertEquals(Intent.ACTION_SEND, target.action)
        assertEquals("image/gif", target.type)
        assertTrue(streamOf(target).toString().endsWith("clip.gif"))
    }

    @Test
    fun aRecordingOfNoKnownKindIsSharedAsAVideo() {
        val activity = screen()

        activity.shareRecording(recording("clip.m4a"))

        val target = chooserTarget(shadowOf(activity).nextStartedActivity)
        assertEquals("video/mp4", target.type)
        assertNotNull(streamOf(target))
    }

    @Test
    fun aCsvIsSharedAsACsv() {
        val activity = screen()

        activity.shareRecording(recording("take.csv"))

        assertEquals("text/csv", chooserTarget(shadowOf(activity).nextStartedActivity).type)
    }

    @Test
    fun aPreviewOfARecordingOpensItAsAVideo() {
        val activity = screen()

        activity.previewRecording(recording("take.mp4"))

        assertEquals("video/mp4", chooserTarget(shadowOf(activity).nextStartedActivity).type)
    }

    @Test
    fun aPreviewOpensThePhonesViewerAndDoesNotShare() {
        val activity = screen()
        val file = recording("take.csv")

        activity.previewRecording(file)

        val target = chooserTarget(shadowOf(activity).nextStartedActivity)
        assertEquals("a preview asked another app to share the file",
            Intent.ACTION_VIEW, target.action)
        assertEquals("text/csv", target.type)
        assertTrue(streamOf(target).toString().endsWith("take.csv"))
    }

    @Test
    fun aDubOpensTheDubScreenWithTheRecordingsName() {
        val activity = screen()
        val file = recording("take.mp4")

        activity.startDub(file)

        val started = shadowOf(activity).nextStartedActivityForResult
        assertNotNull("the dub screen was never opened", started)
        assertEquals(DubActivity::class.java.name, started!!.intent.component?.className)
        assertEquals("take.mp4", started.intent.getStringExtra(DubActivity.EXTRA_SOURCE))
    }
}
