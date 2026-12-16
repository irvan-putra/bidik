package com.vanipy.bidik

import android.Manifest
import android.app.Application
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/**
 * The camera clip length is his to set now, instead of a fixed 20 seconds.
 *
 * What is checked: a fresh install still records 20 s, the button steps
 * through the offered lengths, the choice is remembered, and the countdown
 * and the script pacing follow it.
 */
@RunWith(RobolectricTestRunner::class)
class ClipLengthTest {

    private fun app(): Application = ApplicationProvider.getApplicationContext()

    @Test
    fun aFreshInstallStillRecordsTwentySeconds() {
        assertEquals(20_000L, TeleprompterScript.CLIP_MS)
        assertEquals(20_000L, TeleprompterScript.clipMs(app()))
    }

    @Test
    fun theLengthCyclesThroughTheOfferedChoices() {
        assertEquals(15_000L, TeleprompterScript.nextClipMs(10_000L))
        assertEquals(20_000L, TeleprompterScript.nextClipMs(15_000L))
        assertEquals(30_000L, TeleprompterScript.nextClipMs(20_000L))
        assertEquals(45_000L, TeleprompterScript.nextClipMs(30_000L))
        assertEquals(60_000L, TeleprompterScript.nextClipMs(45_000L))
        assertEquals("wraps back to the shortest", 5_000L, TeleprompterScript.nextClipMs(60_000L))
        assertEquals(
            "an unknown length falls back to the default",
            20_000L,
            TeleprompterScript.nextClipMs(7_000L)
        )
    }

    @Test
    fun theChosenLengthIsRemembered() {
        TeleprompterScript.setClipMs(app(), 45_000L)
        assertEquals(45_000L, TeleprompterScript.clipMs(app()))
        TeleprompterScript.setClipMs(app(), 1_000L)
        assertEquals("too short is clamped, not stored", 5_000L, TeleprompterScript.clipMs(app()))
    }

    @Test
    fun theCountdownFollowsTheChosenLength() {
        assertEquals(30, TeleprompterScript.secondsLeft(0L, 30_000L))
        assertEquals(1, TeleprompterScript.secondsLeft(29_500L, 30_000L))
        assertEquals(0, TeleprompterScript.secondsLeft(30_000L, 30_000L))
        assertEquals("the default clip is still 20 s", 20, TeleprompterScript.secondsLeft(0L))
    }

    @Test
    fun theClipButtonShowsAndChangesTheLength() {
        val application = app()
        shadowOf(application).grantPermissions(
            Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO
        )
        val activity = Robolectric.buildActivity(TeleprompterActivity::class.java).setup().get()
        val button = findButton(activity.window.decorView, "Clip 20s")
        assertTrue("the clip length must be visible on the camera screen", button != null)
        button!!.performClick()
        assertEquals(30_000L, TeleprompterScript.clipMs(application))
        assertTrue(
            "the button must show the new length",
            findButton(activity.window.decorView, "Clip 30s") != null
        )
    }

    companion object {
        fun findButton(v: View, label: String): Button? {
            if (v is Button && v.text.toString() == label) return v
            if (v is ViewGroup) {
                for (i in 0 until v.childCount) {
                    val found = findButton(v.getChildAt(i), label)
                    if (found != null) return found
                }
            }
            return null
        }
    }
}
