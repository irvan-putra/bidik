package com.vanipy.bidik

import android.app.Application
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowAlertDialog
import java.io.File

/**
 * The delete confirmation is answered with Delete for a recording the store
 * will not remove: the one being recorded right now. The store refuses it, and
 * the screen has to say nothing and leave the file alone rather than report a
 * delete that did not happen.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MainActivityDeleteGuardArmsTest {

    private fun app(): Application = ApplicationProvider.getApplicationContext()

    private fun screen(): MainActivity =
        Robolectric.buildActivity(MainActivity::class.java).setup().get().apply {
            workDispatcher = kotlinx.coroutines.Dispatchers.Unconfined
        }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    private fun recording(name: String, bytes: Int = 64): File {
        val dir = File(app().filesDir, "recordings").apply { mkdirs() }
        return File(dir, name).apply { writeBytes(ByteArray(bytes)) }
    }

    @Test
    fun theRecordingInProgressIsNotDeleted() {
        val file = recording("live.mp4")
        RecordingStore.setActive(app(), "live.mp4")
        val activity = screen()

        activity.confirmDeleteRecording(file)
        idle()
        val dialog = ShadowAlertDialog.getLatestAlertDialog()
        assertNotNull("delete did not ask first", dialog)
        dialog!!.getButton(android.app.AlertDialog.BUTTON_POSITIVE).performClick()
        idle()

        assertTrue("the recording in progress was deleted from the phone", file.exists())
        assertFalse("the screen reported a delete that did not happen",
            DiagLog.fullText(app()).contains("\"event\":\"deleted\""))
    }
}
