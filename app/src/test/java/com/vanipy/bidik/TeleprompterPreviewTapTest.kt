package com.vanipy.bidik

import android.app.Application
import android.os.HandlerThread
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * The tap on the script that is not a drag.
 *
 * With the controls hidden, a tap on the block starts a clip; a drag moves the
 * block instead. This is the tap half: the touch goes down and up in the same
 * place, so the screen treats it as a tap and starts the countdown - which says
 * it needs the camera when there is no permission, and that is what it must say.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TeleprompterPreviewTapTest {

    private fun app(): Application = ApplicationProvider.getApplicationContext()

    private fun <T> field(activity: TeleprompterActivity, name: String): T {
        val f = TeleprompterActivity::class.java.getDeclaredField(name)
        f.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        return f.get(activity) as T
    }

    private fun setField(activity: TeleprompterActivity, name: String, value: Any?) {
        val f = TeleprompterActivity::class.java.getDeclaredField(name)
        f.isAccessible = true
        f.set(activity, value)
    }

    private fun status(activity: TeleprompterActivity): String =
        field<TextView>(activity, "statusLine").text.toString()

    private fun idle(activity: TeleprompterActivity) {
        shadowOf(Looper.getMainLooper()).idle()
        field<HandlerThread?>(activity, "cameraThread")?.let { shadowOf(it.looper).idle() }
        shadowOf(Looper.getMainLooper()).idle()
    }

    @Test
    fun aTapOnTheHiddenScriptStartsTheCountdown() {
        shadowOf(app()).grantPermissions(
            android.Manifest.permission.CAMERA, android.Manifest.permission.RECORD_AUDIO
        )
        val activity = Robolectric.buildActivity(TeleprompterActivity::class.java).setup().get()
        val listener = field<View.OnTouchListener>(activity, "dragOverlay")
        val block = field<View>(activity, "promptScroll")
        setField(activity, "editing", false)
        val hide = TeleprompterActivity::class.java.getDeclaredMethod("hideControls")
        hide.isAccessible = true
        hide.invoke(activity)
        idle(activity)

        val now = SystemClock.uptimeMillis()
        val down = MotionEvent.obtain(now, now, MotionEvent.ACTION_DOWN, 40f, 40f, 0)
        val up = MotionEvent.obtain(now, now + 40, MotionEvent.ACTION_UP, 41f, 41f, 0)
        val handledDown = listener.onTouch(block, down)
        val handledUp = listener.onTouch(block, up)
        idle(activity)
        down.recycle()
        up.recycle()

        org.junit.Assert.assertTrue(
            "the tap did not start the countdown: down=" + handledDown + " up=" + handledUp +
                " status=[" + status(activity) +
                "] hidden=" + field<Boolean>(activity, "controlsHidden") +
                " counting=" + activity.countingNow(),
            activity.countingNow())
        assertEquals("the block moved when the touch was a tap",
            "0,0", "${field<Int>(activity, "overlayOffsetX")},${field<Int>(activity, "overlayOffsetY")}")
    }
}
