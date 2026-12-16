package com.vanipy.bidik

import android.view.View
import android.view.ViewGroup
import android.widget.Button
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner

/**
 * Hide takes the screen recording's own controls out of the shot, not the
 * whole app.
 *
 * His words: "i meant that Hide button in home screen to hide the screen
 * recording, not everything". So the status line and the recording panel
 * go, and the title row, the camera section and the saved clips stay where
 * they are and stay usable.
 */
@RunWith(RobolectricTestRunner::class)
class HideControlsTest {

    private fun home(): MainActivity {
        val activity = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        Thread.sleep(1_000)
        return activity
    }

    @Test
    fun hideTakesTheRecordingPanelAndStatusOutAndShowBringsThemBack() {
        val activity = home()
        val root = activity.window.decorView
        assertTrue("the recording panel starts on screen", findButton(root, "Record screen")!!.isShown)
        assertEquals(View.VISIBLE, activity.status.visibility)

        findButton(root, "Hide")!!.performClick()

        assertTrue("the screen must report the hide", activity.controlsAreHidden())
        assertEquals("the recording panel must be out of the shot", View.GONE, activity.recordSectionView().visibility)
        assertFalse("nothing from the panel may stay visible", findButton(root, "Record screen")!!.isShown)
        assertEquals("the status line must be out of the shot", View.GONE, activity.status.visibility)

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
        assertNotNull("the button must offer the way back", findButton(root, "Show"))

        findButton(root, "Show")!!.performClick()
        assertFalse("Show must bring the controls back", activity.controlsAreHidden())
        assertEquals(View.VISIBLE, activity.recordSectionView().visibility)
        assertEquals(View.VISIBLE, activity.status.visibility)
        assertTrue("the recording panel is usable again", findButton(root, "Record screen")!!.isShown)
    }

    @Test
    fun theRecordingItselfKeepsRunningThroughAHide() {
        val activity = home()
        // No recording is started here (the consent flow needs a device), so
        // this only pins the intent: Hide touches views, never the service.
        activity.hideControls()
        assertEquals(View.GONE, activity.recordSectionView().visibility)
        activity.showControls()
        assertEquals(View.VISIBLE, activity.recordSectionView().visibility)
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
