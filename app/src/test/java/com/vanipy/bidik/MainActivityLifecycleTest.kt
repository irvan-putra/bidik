package com.vanipy.bidik

import android.app.Application
import android.os.Looper
import kotlinx.coroutines.isActive
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowAlertDialog
import java.io.File

/**
 * The home screen's lifecycle: deleting a recording asks first and then
 * removes it, the export marker left by a killed process is cleared and logged
 * on the next start, the foreground gate follows the screen, and trimming
 * memory is recorded.
 */
@RunWith(RobolectricTestRunner::class)
class MainActivityLifecycleTest {

    private fun app(): Application = ApplicationProvider.getApplicationContext()

    private fun recording(name: String): File {
        val dir = File(app().filesDir, "recordings").apply { mkdirs() }
        return File(dir, name).apply { writeBytes(byteArrayOf(1, 2, 3, 4)) }
    }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    @Test
    fun deletingARecordingAsksFirstAndThenRemovesTheFile() {
        val activity = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        val file = recording("old.mp4")

        activity.confirmDeleteRecording(file)
        idle()
        assertTrue("the file was removed before he answered", file.exists())
        ShadowAlertDialog.getLatestAlertDialog()!!
            .getButton(android.app.AlertDialog.BUTTON_POSITIVE).performClick()
        idle()

        assertFalse("the deleted recording is still on the phone", file.exists())
    }

    @Test
    fun cancellingTheDeleteLeavesTheRecordingAlone() {
        val activity = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        val file = recording("keep.mp4")

        activity.confirmDeleteRecording(file)
        idle()
        ShadowAlertDialog.getLatestAlertDialog()!!
            .getButton(android.app.AlertDialog.BUTTON_NEGATIVE).performClick()
        idle()

        assertTrue("the recording was deleted after he cancelled", file.exists())
    }

    @Test
    fun aMarkerLeftByAKilledExportIsClearedAndLoggedOnTheNextStart() {
        val marker = File(app().cacheDir, "mp4-export-running")
        marker.parentFile?.mkdirs()
        marker.writeText("running")

        Robolectric.buildActivity(MainActivity::class.java).setup()

        assertFalse("the interrupted export marker was left behind", marker.exists())
        assertTrue("the interrupted export was not recorded in the log",
            DiagLog.exportText(app()).contains("interrupted"))
    }

    @Test
    fun theReasonTheLastProcessDiedIsRecorded() {
        val manager = app().getSystemService(android.content.Context.ACTIVITY_SERVICE)
            as android.app.ActivityManager
        shadowOf(manager).addApplicationExitInfo(
            app().packageName, 1234, android.app.ApplicationExitInfo.REASON_LOW_MEMORY, 100
        )

        Robolectric.buildActivity(MainActivity::class.java).setup()

        val log = DiagLog.exportText(app())
        assertTrue("the previous exit was not recorded: $log",
            log.contains("previous_exit") && log.contains("exit=low_memory"))
    }

    @Test
    fun anExitReasonTheAppDoesNotKnowIsRecordedAsOther() {
        val manager = app().getSystemService(android.content.Context.ACTIVITY_SERVICE)
            as android.app.ActivityManager
        shadowOf(manager).addApplicationExitInfo(
            app().packageName, 4321, 999, 100
        )

        Robolectric.buildActivity(MainActivity::class.java).setup()

        val log = DiagLog.exportText(app())
        assertTrue("an unknown exit reason was not recorded: $log",
            log.contains("previous_exit") && log.contains("exit=other"))
    }

    @Test
    fun theForegroundGateFollowsTheScreen() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()

        controller.pause().stop()
        assertFalse("heavy work was still allowed with the screen gone",
            ForegroundGate.foreground)

        controller.start().resume()
        assertTrue("heavy work was still paused with the screen back",
            ForegroundGate.foreground)
    }

    @Test
    fun trimmingMemoryIsRecorded() {
        val activity = Robolectric.buildActivity(MainActivity::class.java).setup().get()

        activity.onTrimMemory(android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW)

        assertTrue("the trim was not recorded",
            DiagLog.exportText(app()).contains("trim_memory"))
        assertTrue("the trim did not record its level",
            DiagLog.exportText(app()).contains("level="))
    }

    @Test
    fun destroyingTheScreenCancelsItsWork() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val activity = controller.get()
        val field = MainActivity::class.java.getDeclaredField("scope").apply { isAccessible = true }
        val scope = field.get(activity) as kotlinx.coroutines.CoroutineScope
        assertTrue("the screen's work was already cancelled before it closed", scope.isActive)

        controller.pause().stop().destroy()

        assertFalse("the screen's work outlived it", scope.isActive)
    }
}
