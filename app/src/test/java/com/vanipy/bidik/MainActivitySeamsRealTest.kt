package com.vanipy.bidik

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import java.io.File

/**
 * The real call behind each seam, driven on a file that is not a recording.
 *
 * Every seam in this screen exists because a JVM cannot run the platform call
 * it wraps. That makes the default worth checking on its own terms: it must be
 * wired to the real thing, and the real thing must refuse a file with no track
 * instead of writing something that claims to be a copy.
 */
@RunWith(RobolectricTestRunner::class)
class MainActivitySeamsRealTest {

    private fun activity(): MainActivity =
        Robolectric.buildActivity(MainActivity::class.java).setup().get()

    private fun notARecording(name: String = "notes.txt"): File {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val dir = File(app.filesDir, "recordings").apply { mkdirs() }
        return File(dir, name).apply { writeText("this is not a video") }
    }

    @Test(timeout = 20_000)
    fun theRealFrameSourceOfAFileWithNoTrackReportsNoDuration() {
        val activity = activity()
        val source = activity.trimFrameSource(notARecording())

        assertTrue("a text file reported a duration: ${source.durationMs()}",
            source.durationMs() <= 0)
        source.close()
    }

    @Test(timeout = 20_000)
    fun theRealGridOfAFileWithNoTrackIsNothing() {
        val activity = activity()

        assertNull("a text file produced a frame grid",
            activity.seamGrid(notARecording(), 0L))
    }

    @Test(timeout = 20_000)
    fun theRealGifExportRefusesAFileWithNoTrack() {
        val activity = activity()
        val target = File(activity.cacheDir, "out.gif.part")

        val thrown = try {
            activity.gifExport(notARecording(), 0L, 1_000L, target, ExportProgress("test")) { false }
            null
        } catch (e: Throwable) {
            e
        }

        assertNotNull("the real GIF export accepted a file with no video track", thrown)
        assertTrue("a partial GIF was left behind", !target.exists() || target.length() == 0L)
    }

    @Test(timeout = 20_000)
    fun theRealCopyCutRefusesAFileWithNoTrack() {
        val activity = activity()
        val target = File(activity.cacheDir, "cut.mp4.part")

        val thrown = try {
            activity.trimMp4(notARecording(), 0L, 1_000L, target, { false }, ExportProgress("test"))
            null
        } catch (e: Throwable) {
            e
        }

        assertNotNull("the real copy-cut accepted a file with no video track", thrown)
    }

    @Test(timeout = 20_000)
    fun theRealExactCutRefusesAFileWithNoTrack() {
        val activity = activity()
        val target = File(activity.cacheDir, "exact.mp4.part")

        val thrown = try {
            activity.trimMp4Exact(notARecording(), 0L, 1_000L, target, { false },
                ExportProgress("test")) { _, _ -> }
            null
        } catch (e: Throwable) {
            e
        }

        assertNotNull("the real exact cut accepted a file with no video track", thrown)
    }

    @Test(timeout = 20_000)
    fun theRealCleanerOfAFileWithNoTrackFindsNothingToClean() {
        val activity = activity()

        val plan = activity.planCleaner(notARecording())

        assertTrue("a text file was reported as worth cleaning", !plan.usable)
    }

    @Test(timeout = 20_000)
    fun theRealCleaningRefusesAFileWithNoTrack() {
        val activity = activity()
        val target = File(activity.cacheDir, "clean.mp4.part")

        val thrown = try {
            activity.cleanSound(notARecording(), target) { _, _ -> }
            null
        } catch (e: Throwable) {
            e
        }

        assertNotNull("the real cleaner accepted a file with no audio track", thrown)
    }
}
