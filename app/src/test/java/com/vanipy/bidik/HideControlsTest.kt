package com.vanipy.bidik

import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner

/**
 * The home screen leads with the camera, and Hide belongs to the screen
 * recording panel.
 *
 * His reason: he is sharing Bidik for camera clips, so the camera section
 * comes first and the screen recording panel sits below it, with its own
 * Hide inside it rather than on the title row.
 */
@RunWith(RobolectricTestRunner::class)
class HideControlsTest {

    private fun home(): MainActivity {
        val activity = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        Thread.sleep(1_000)
        return activity
    }

    @Test
    fun theCameraSectionComesBeforeTheScreenRecordingPanel() {
        val activity = home()
        val column = activity.recordSectionView().parent as ViewGroup
        val cameraAt = indexOfChildContaining(column, "Open the teleprompter")
        val recordingAt = indexOf(column, activity.recordSectionView())
        assertTrue("the camera section must be found: $cameraAt", cameraAt >= 0)
        assertTrue("the recording panel must be found: $recordingAt", recordingAt >= 0)
        assertTrue(
            "the camera section must come first (camera $cameraAt, recording $recordingAt)",
            cameraAt < recordingAt
        )
    }

    @Test
    fun theHideButtonSitsInsideTheRecordingPanelAndNotOnTheTitleRow() {
        val activity = home()
        val hide = activity.hideButtonView()
        assertTrue("Hide must be in the tree", hide.isAttachedToWindow || hide.parent != null)
        assertTrue(
            "Hide must live inside the screen recording section",
            isInside(hide, activity.recordSectionView())
        )
        val titleRow = findText(activity.window.decorView, "bidik " + BuildConfig.VERSION_NAME)!!.parent as ViewGroup
        assertFalse("Hide must not sit on the title row", findButton(titleRow, "Hide") != null)
        assertTrue("Diagnostics stays on the title row", findButton(titleRow, "Diagnostics") != null)
    }

    @Test
    fun hideTakesThePanelOutAndLeavesTheWayBack() {
        val activity = home()
        val root = activity.window.decorView
        assertTrue("the recording panel starts on screen", findButton(root, "Record screen")!!.isShown)

        findButton(root, "Hide")!!.performClick()

        assertTrue("the screen must report the hide", activity.controlsAreHidden())
        assertEquals("the status line must be out of the shot", View.GONE, activity.status.visibility)
        assertFalse("nothing from the panel may stay visible", findButton(root, "Record screen")!!.isShown)
        assertFalse(
            "the panel's title must go too",
            findText(root, "Screen recording")!!.isShown
        )
        assertNotNull("the way back must stay", findButton(root, "Show"))
        assertTrue("Show must be on screen", findButton(root, "Show")!!.isShown)

        // The rest of the app is untouched and still usable.
        assertTrue(
            "the build must still be on screen",
            findText(root, "bidik " + BuildConfig.VERSION_NAME)!!.isShown
        )
        assertTrue("Diagnostics must still be reachable", findButton(root, "Diagnostics")!!.isShown)
        assertTrue(
            "the camera section must still be reachable",
            findButton(root, "Open the teleprompter")!!.isShown
        )

        findButton(root, "Show")!!.performClick()
        assertFalse("Show must bring the controls back", activity.controlsAreHidden())
        assertEquals(View.VISIBLE, activity.status.visibility)
        assertTrue("the recording panel is usable again", findButton(root, "Record screen")!!.isShown)
    }

    private fun indexOf(parent: ViewGroup, child: View): Int {
        for (i in 0 until parent.childCount) if (parent.getChildAt(i) === child) return i
        return -1
    }

    private fun indexOfChildContaining(parent: ViewGroup, label: String): Int {
        for (i in 0 until parent.childCount) {
            if (findButton(parent.getChildAt(i), label) != null) return i
        }
        return -1
    }

    private fun isInside(node: View, container: View): Boolean {
        var at: View? = node
        while (at != null) {
            if (at === container) return true
            at = at.parent as? View
        }
        return false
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
