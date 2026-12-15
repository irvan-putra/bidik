package com.vanipy.bidik

import android.Manifest
import android.app.Application
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.GraphicsMode

/**
 * The 0.1.18 phone bug: the first real clip had no audio track at all.
 *
 * The microphone state was only ever learned from the permission dialog's
 * callback, and that dialog was only opened while the camera was still
 * missing - so a phone that had already allowed the camera recorded video
 * with no audio stream, silently. These tests pin the fix: with the camera
 * allowed and the microphone not, the screen must offer a way to turn the
 * microphone on, and with both allowed there must be nothing to fix.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TeleprompterSoundTest {

    private fun launch(vararg granted: String): TeleprompterActivity {
        val app = ApplicationProvider.getApplicationContext<Application>()
        shadowOf(app).grantPermissions(*granted)
        return Robolectric.buildActivity(TeleprompterActivity::class.java).setup().get()
    }

    private fun visibleButtons(root: View): List<String> {
        val out = ArrayList<String>()
        fun walk(view: View) {
            if (view is Button && view.visibility == View.VISIBLE) {
                out.add(view.text.toString())
            }
            if (view is ViewGroup) for (i in 0 until view.childCount) walk(view.getChildAt(i))
        }
        walk(root)
        return out
    }

    private fun texts(root: View): List<String> {
        val out = ArrayList<String>()
        fun walk(view: View) {
            if (view is TextView) out.add(view.text.toString())
            if (view is ViewGroup) for (i in 0 until view.childCount) walk(view.getChildAt(i))
        }
        walk(root)
        return out
    }

    @Test
    fun withOnlyTheCameraAllowedTheMicrophoneCanStillBeTurnedOn() {
        val activity = launch(Manifest.permission.CAMERA)
        val buttons = visibleButtons(activity.window.decorView)
        assertTrue(
            "no way to turn the microphone on: $buttons",
            buttons.any { it.contains("Allow sound", ignoreCase = true) }
        )
    }

    @Test
    fun theStatusSaysTheClipWouldBeSilent() {
        val activity = launch(Manifest.permission.CAMERA)
        val shown = texts(activity.window.decorView)
        assertTrue(
            "the screen does not warn that sound is off: $shown",
            shown.any { it.contains("sound is off", ignoreCase = true) }
        )
    }

    @Test
    fun withTheMicrophoneAllowedThereIsNothingToFix() {
        val activity = launch(
            Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO
        )
        assertTrue(activity.micGrantedNow())
        val buttons = visibleButtons(activity.window.decorView)
        assertFalse(
            "Allow sound shown although the microphone is allowed: $buttons",
            buttons.any { it.contains("Allow sound", ignoreCase = true) }
        )
        val shown = texts(activity.window.decorView)
        assertTrue(
            "no ready line when the clip would have sound: $shown",
            shown.any { it.contains("ready", ignoreCase = true) }
        )
    }
}
