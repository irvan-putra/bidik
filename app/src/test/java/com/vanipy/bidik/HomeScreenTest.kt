package com.vanipy.bidik

import android.view.View
import android.view.ViewGroup
import android.widget.Button
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner

/**
 * The home screen is the saved clips, with a button to each recorder.
 *
 * His shape: "the home screen is mostly about the clips we have" - so the
 * clips are the home screen, each recorder is its own screen with its own
 * settings, and the screen recording settings are not on the home screen at
 * all.
 */
@RunWith(RobolectricTestRunner::class)
class HomeScreenTest {

    private fun home(): MainActivity {
        val activity = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        Thread.sleep(1_000)
        return activity
    }

    @Test
    fun theHomeScreenIsTheClipsWithOneButtonPerRecorder() {
        val activity = home()
        val root = activity.window.decorView
        assertTrue("the camera recorder must be one tap away", findButton(root, "Camera")!!.isShown)
        assertTrue("the screen recorder must be one tap away", findButton(root, "Screen recording")!!.isShown)
        assertTrue(
            "the build must be on the title row",
            findText(root, "bidik " + BuildConfig.VERSION_NAME)!!.isShown
        )
        assertTrue("Diagnostics stays on the title row", findButton(root, "Diagnostics")!!.isShown)
        // The screen recording panel is not on the home screen any more.
        assertTrue("the record button must not be here", findButton(root, "Record screen") == null)
        assertTrue("the recording settings must not be here", findText(root, "Start delay") == null)
        assertTrue("the recording settings must not be here", findText(root, "Handycam shake") == null)
    }

    /**
     * The screen recording screen carries its own settings and no Hide.
     *
     * He asked for a Hide button here, then told us what he meant: "hiding
     * the controls is useless feature in screen recording screen". It hid
     * the panel that holds the Record button and left the header strip in
     * the shot, so it is gone rather than improved. The camera screen keeps
     * its own, where hiding is about a shot being taken.
     */
    @Test
    fun theScreenRecordingScreenCarriesTheSettingsAndNoHideButton() {
        val activity = Robolectric.buildActivity(ScreenRecordActivity::class.java).setup().get()
        val root = activity.window.decorView
        assertTrue("the delay setting lives here", findText(root, "Start delay") != null)
        assertTrue("the auto stop setting lives here", findText(root, "Auto-stop") != null)
        assertTrue("the record button lives here", findButton(root, "Record screen") != null)
        assertTrue("Hide must be gone from this screen", findButton(root, "Hide") == null)
        assertTrue("and so must its way back", findButton(root, "Show") == null)
        assertEquals("the panel opens visible", View.VISIBLE, activity.panelView().visibility)
        // A different control with a different job, and it stays.
        assertTrue("the system bar switch stays", findText(root, "Hide system bars") != null)
    }

    /**
     * Nothing can leave this screen in a state only the old Hide produced:
     * from first open, through the service reporting a running session, the
     * panel and the status line stay visible and the record button stays
     * there.
     */
    @Test
    fun theScreenRecordingScreenStaysWholeThroughARecording() {
        val activity = Robolectric.buildActivity(ScreenRecordActivity::class.java).setup().get()
        val root = activity.window.decorView
        assertEquals("nothing hides the panel on open", View.VISIBLE, activity.panelView().visibility)
        assertEquals("nor the status line", View.VISIBLE, activity.statusView().visibility)

        val intent = android.content.Intent(ScreenRecordService.ACTION_STATUS)
            .setPackage(activity.packageName)
            .putExtra(ScreenRecordService.EXTRA_STATE, ScreenRecordService.STATE_RECORDING)
        activity.sendBroadcast(intent)
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()

        assertTrue(
            "the status line reports the recording, was: " + activity.statusView().text,
            activity.statusView().text.toString().contains("recording the screen")
        )
        assertEquals("the panel stays visible", View.VISIBLE, activity.panelView().visibility)
        assertEquals("the status line stays visible", View.VISIBLE, activity.statusView().visibility)
        assertTrue("the record button stays", findButton(root, "Record screen") != null)
        assertTrue("Diagnostics stays", findButton(root, "Diagnostics") != null)
    }

    @Test
    fun eachValueOptionSitsOnOneLine() {
        val activity = Robolectric.buildActivity(ScreenRecordActivity::class.java).setup().get()
        val root = activity.window.decorView
        val label = findText(root, "Start delay")!!
        val row = label.parent as ViewGroup
        var sliders = 0
        var fields = 0
        for (i in 0 until row.childCount) {
            if (row.getChildAt(i) is android.widget.SeekBar) sliders++
            if (row.getChildAt(i) is android.widget.EditText) fields++
        }
        assertEquals("the slider must share the label's line", 1, sliders)
        assertEquals("the number must share it too", 1, fields)
    }

    /**
     * Every activity the home screen opens must be declared in the manifest.
     *
     * 0.1.35 shipped without this entry, so tapping "Record the screen"
     * threw ActivityNotFoundException and the app closed with Android's
     * "bidik has a bug" dialog. Launching the activity directly in a test
     * does not catch that, because a direct launch never goes through the
     * package manager; asking the package manager does.
     */
    @Test
    fun theScreenRecordingScreenIsDeclaredInTheManifest() {
        val app = androidx.test.core.app.ApplicationProvider
            .getApplicationContext<android.app.Application>()
        val declared = try {
            app.packageManager.getActivityInfo(
                android.content.ComponentName(app, ScreenRecordActivity::class.java), 0
            )
            true
        } catch (_: android.content.pm.PackageManager.NameNotFoundException) {
            false
        }
        assertTrue("ScreenRecordActivity must be declared in the manifest", declared)
        val activity = home()
        findButton(activity.window.decorView, "Screen recording")!!.performClick()
        val started = org.robolectric.Shadows.shadowOf(activity).nextStartedActivity
        assertNotNull("the Screen recording button must start a screen", started)
        assertEquals(
            ScreenRecordActivity::class.java.name,
            started!!.component?.className
        )
    }

    @Test
    fun everyClipActionIsOneLineAndEqualWidth() {
        val app = androidx.test.core.app.ApplicationProvider
            .getApplicationContext<android.app.Application>()
        val dir = RecordingStore.dir(app)
        dir.mkdirs()
        val mp4 = java.io.File(dir, "bidik-20261216-213000.mp4")
        mp4.writeBytes(ByteArray(1024) { it.toByte() })
        val activity = home()
        val root = activity.window.decorView
        for (label in listOf("Trim", "Dub", "Louder", "Clean up", "View", "Share", "Delete")) {
            val button = findButton(root, label)
            assertNotNull("$label must be on the clip row", button)
            assertEquals("$label must stay on one line", 1, button!!.maxLines)
            assertTrue("$label must not be all caps", !button.isAllCaps)
        }
        val clean = findButton(root, "Clean up")!!
        val params = clean.layoutParams as android.widget.LinearLayout.LayoutParams
        assertEquals("each clip action takes an equal share", 0, params.width)
        assertEquals(1f, params.weight, 0.001f)
        mp4.delete()
    }

    /**
     * A status line that says what a measurement is doing must not outlive
     * the flow. His 0.1.35 report: he tapped Louder, cancelled the
     * confirmation, and "measuring the sound of ..." stayed on screen with no
     * way back to a clean state.
     */
    @Test
    fun cancellingTheLouderConfirmationLeavesNoStatusBehind() {
        val activity = home()
        val plan = AudioLoudness.Plan(
            AudioLoudness.Levels(peakDb = -20.0, meanDb = -30.0, hasAudio = true, durationMs = 4_000),
            gain = AudioGain.gainFor(0.1)
        )
        activity.status.text = "measuring the sound of something.mp4..."
        activity.confirmLouderForTest(java.io.File("something.mp4"), plan)

        val dialog = org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog()
        assertNotNull("the confirmation must appear", dialog)
        assertEquals("the measuring line must not survive the dialog", "", activity.status.text.toString())

        dialog!!.getButton(android.content.DialogInterface.BUTTON_NEGATIVE).performClick()
        assertEquals("cancel must leave a clean status line", "", activity.status.text.toString())
    }

    private fun findButton(v: View, label: String): Button? {
        if (v is Button && v.text.toString() == label) return v
        if (v is ViewGroup) {
            for (i in 0 until v.childCount) {
                val found = findButton(v.getChildAt(i), label)
                if (found != null) return found
            }
        }
        return null
    }

    private fun findText(v: View, label: String): android.widget.TextView? {
        if (v is android.widget.TextView && v.text.toString() == label) return v
        if (v is ViewGroup) {
            for (i in 0 until v.childCount) {
                val found = findText(v.getChildAt(i), label)
                if (found != null) return found
            }
        }
        return null
    }
}
