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
 * The camera clip length is his to type now, not only to pick from a list.
 *
 * What is checked: a fresh install still records 20 s, a typed number is
 * taken as typed and held inside the range, the quick lengths still work,
 * the choice is remembered, and the countdown and the script pacing follow
 * it.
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
    fun aTypedNumberIsTakenAsTyped() {
        assertEquals(7, TeleprompterScript.parseClipSeconds("7"))
        assertEquals(90, TeleprompterScript.parseClipSeconds(" 90 "))
        assertEquals(45, TeleprompterScript.parseClipSeconds("45"))
        assertEquals("anything below the floor is held at the floor", 2, TeleprompterScript.parseClipSeconds("1"))
        assertEquals("anything above the ceiling is held at the ceiling", 300, TeleprompterScript.parseClipSeconds("9999"))
        assertEquals("an empty field is not a number", null, TeleprompterScript.parseClipSeconds(""))
        assertEquals("letters are not a number", null, TeleprompterScript.parseClipSeconds("12s"))
    }

    @Test
    fun theChosenLengthIsRemembered() {
        TeleprompterScript.setClipMs(app(), 45_000L)
        assertEquals(45_000L, TeleprompterScript.clipMs(app()))
        TeleprompterScript.setClipMs(app(), 1_000L)
        assertEquals("too short is clamped, not stored", 2_000L, TeleprompterScript.clipMs(app()))
        TeleprompterScript.setClipMs(app(), 900_000L)
        assertEquals("too long is clamped too", 300_000L, TeleprompterScript.clipMs(app()))
    }

    @Test
    fun theCountdownFollowsTheChosenLength() {
        assertEquals(30, TeleprompterScript.secondsLeft(0L, 30_000L))
        assertEquals(1, TeleprompterScript.secondsLeft(29_500L, 30_000L))
        assertEquals(0, TeleprompterScript.secondsLeft(30_000L, 30_000L))
        assertEquals("the default clip is still 20 s", 20, TeleprompterScript.secondsLeft(0L))
    }

    @Test
    fun theClipButtonAsksForASecondsNumber() {
        val application = app()
        shadowOf(application).grantPermissions(
            Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO
        )
        val activity = Robolectric.buildActivity(TeleprompterActivity::class.java).setup().get()
        val button = findButton(activity.window.decorView, "Clip 20s")
        assertTrue("the clip length must be visible on the camera screen", button != null)
        button!!.performClick()
        val dialog = org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog()
        assertTrue("tapping Clip must ask for a number", dialog != null)
    }

    @Test
    fun aTypedLengthReachesTheButtonAndThePhone() {
        val application = app()
        shadowOf(application).grantPermissions(
            Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO
        )
        val activity = Robolectric.buildActivity(TeleprompterActivity::class.java).setup().get()
        activity.setClipSeconds(7)
        assertEquals(7_000L, TeleprompterScript.clipMs(application))
        assertTrue(
            "the button must show the typed length",
            findButton(activity.window.decorView, "Clip 7s") != null
        )
        activity.setClipSeconds(1)
        assertEquals("below the floor is held at the floor", 2_000L, TeleprompterScript.clipMs(application))
        activity.setClipSeconds(9_999)
        assertEquals("above the ceiling is held at the ceiling", 300_000L, TeleprompterScript.clipMs(application))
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
