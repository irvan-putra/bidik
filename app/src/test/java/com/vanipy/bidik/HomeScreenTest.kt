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
 * The home screen is the camera, the script and the saved clips; the screen
 * recording panel opens from Menu.
 *
 * His reason: he shares Bidik for camera clips, and he wants his saved clips
 * on the home screen. The recording panel is there when he wants it, and a
 * panel that is closed cannot be in the shot of a screen recording.
 */
@RunWith(RobolectricTestRunner::class)
class HomeScreenTest {

    private fun home(): MainActivity {
        val activity = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        Thread.sleep(1_000)
        return activity
    }

    @Test
    fun theHomeScreenShowsTheCameraAndTheClipsAndKeepsThePanelClosed() {
        val activity = home()
        val root = activity.window.decorView
        assertTrue("the camera section leads", findButton(root, "Open the teleprompter")!!.isShown)
        assertTrue(
            "the build must be on the title row",
            findText(root, "bidik " + BuildConfig.VERSION_NAME)!!.isShown
        )
        assertTrue("Diagnostics stays on the title row", findButton(root, "Diagnostics")!!.isShown)
        assertTrue("the menu must be reachable", findButton(root, "Menu")!!.isShown)
        assertEquals(
            "the screen recording panel starts closed",
            View.GONE,
            activity.recordSectionView().visibility
        )
        assertTrue("the panel's own controls must not be in the shot", !findButton(root, "Record screen")!!.isShown)
    }

    @Test
    fun menuOpensThePanelAndCloseTakesItAwayAgain() {
        val activity = home()
        val root = activity.window.decorView

        findButton(root, "Menu")!!.performClick()
        assertEquals("Menu must open the panel", View.VISIBLE, activity.recordSectionView().visibility)
        assertTrue("the recording button must be usable", findButton(root, "Record screen")!!.isShown)
        assertNotNull("the way back must be there", findButton(root, "Close"))

        findButton(root, "Close")!!.performClick()
        assertEquals("Close must take the panel away", View.GONE, activity.recordSectionView().visibility)
        assertTrue("the menu must come back", findButton(root, "Menu")!!.isShown)
        assertTrue(
            "the camera section stays usable throughout",
            findButton(root, "Open the teleprompter")!!.isShown
        )
    }

    @Test
    fun theValueOptionsSitOnOneLineEach() {
        val activity = home()
        activity.showControls()
        val root = activity.window.decorView
        val delay = findText(root, "Start delay")!!
        val field = findText(root, "3")!!
        // The number and its label share a row: same parent, one line.
        assertTrue("the value must sit in the label's own row", delay.parent === field.parent)
        val row = delay.parent as ViewGroup
        var sliders = 0
        for (i in 0 until row.childCount) if (row.getChildAt(i) is android.widget.SeekBar) sliders++
        assertEquals("the slider must be on that same line", 1, sliders)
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
