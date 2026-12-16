package com.vanipy.bidik

import android.os.Looper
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
import org.robolectric.Shadows.shadowOf
import java.time.Duration

/**
 * Hide takes Bidik's own chrome out of a screen recording.
 *
 * He asked for a way to keep the app's own UI out of the shot. The "Hide
 * system bars" switch already crops the Android bars out of the video;
 * this is the app's own panel, which was in the shot every time he came
 * back to Bidik while recording.
 */
@RunWith(RobolectricTestRunner::class)
class HideControlsTest {

    private fun home(): MainActivity {
        val activity = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        Thread.sleep(1_000)
        return activity
    }

    @Test
    fun hideTakesTheChromeOutAndATapBringsItBack() {
        val activity = home()
        val root = activity.window.decorView
        assertNotNull("the Hide button must be on the home screen", findButton(root, "Hide"))

        findButton(root, "Hide")!!.performClick()
        assertTrue("the chrome must be hidden after Hide", activity.controlsAreHidden())
        assertFalse(
            "the title row must be out of the shot",
            findText(root, "bidik " + BuildConfig.VERSION_NAME)!!.isShown
        )
        assertEquals(View.VISIBLE, activity.hiddenSurfaceView().visibility)
        assertFalse(
            "Diagnostics must be out of the shot too",
            findButton(root, "Diagnostics")!!.isShown
        )

        // The way back clears itself, so even that line is not in the shot.
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(MainActivity.HIDDEN_HINT_MS + 1_000))
        assertEquals("", activity.hiddenHintView().text.toString())

        activity.hiddenSurfaceView().performClick()
        assertFalse("a tap on the empty surface brings the controls back", activity.controlsAreHidden())
        assertTrue(
            "the title row must be back",
            findText(root, "bidik " + BuildConfig.VERSION_NAME)!!.isShown
        )
        assertEquals(View.GONE, activity.hiddenSurfaceView().visibility)
    }

    @Test
    fun theHintComesBackOnASecondHide() {
        val activity = home()
        activity.hideControls()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(MainActivity.HIDDEN_HINT_MS + 1_000))
        assertEquals("", activity.hiddenHintView().text.toString())
        activity.showControls()
        activity.hideControls()
        assertEquals(
            "hiding again must say how to come back",
            MainActivity.HIDDEN_HINT,
            activity.hiddenHintView().text.toString()
        )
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
