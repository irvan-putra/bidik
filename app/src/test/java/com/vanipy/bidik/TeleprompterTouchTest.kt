package com.vanipy.bidik

import android.Manifest
import android.app.Application
import android.content.Context
import android.graphics.SurfaceTexture
import android.os.Looper
import android.view.MotionEvent
import android.view.Surface
import android.view.View
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * The touch that separates a drag of the script block from a tap on the
 * picture, and what a tap does in each of the screen's three states.
 *
 * The listener is the screen's own; the events are real `MotionEvent`s fed
 * through it, so the arms under test are the ones a finger reaches. The
 * arithmetic that decides drag-or-tap lives in [OverlayDrag] and is proven
 * there; this file proves the screen carries its answer into its own fields
 * and acts on it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TeleprompterTouchTest {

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

    /** The screen opens in its editing state, where the block does not drag. */
    private fun notEditing(activity: TeleprompterActivity) = setField(activity, "editing", false)

    private fun hide(activity: TeleprompterActivity) {
        val m = TeleprompterActivity::class.java.getDeclaredMethod("hideControls")
        m.isAccessible = true
        m.invoke(activity)
    }

    private fun screen(): TeleprompterActivity {
        shadowOf(app()).grantPermissions(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)
        return Robolectric.buildActivity(TeleprompterActivity::class.java).setup().get()
    }

    private fun listener(activity: TeleprompterActivity): View.OnTouchListener =
        field<View.OnTouchListener>(activity, "dragOverlay")

    private fun event(action: Int, x: Float, y: Float): MotionEvent =
        MotionEvent.obtain(0L, 0L, action, x, y, 0)

    @Test
    fun aTouchThatStaysPutIsATapAndNotADrag() {
        val activity = screen()
        notEditing(activity)
        val listener = listener(activity)
        val before = field<Float>(activity, "overlayOffsetX")

        assertTrue(listener.onTouch(null, event(MotionEvent.ACTION_DOWN, 100f, 200f)))
        assertTrue(listener.onTouch(null, event(MotionEvent.ACTION_MOVE, 101f, 201f)))
        assertTrue(listener.onTouch(null, event(MotionEvent.ACTION_UP, 101f, 201f)))

        assertFalse("a touch inside the slop was called a drag", field<Boolean>(activity, "dragged"))
        assertEquals("a tap moved the block", before, field<Float>(activity, "overlayOffsetX"), 0.01f)
    }

    @Test
    fun aTouchThatTravelsIsADragAndMovesTheBlock() {
        val activity = screen()
        notEditing(activity)
        val listener = listener(activity)
        val before = field<Float>(activity, "overlayOffsetX")

        listener.onTouch(null, event(MotionEvent.ACTION_DOWN, 100f, 200f))
        listener.onTouch(null, event(MotionEvent.ACTION_MOVE, 400f, 200f))

        assertTrue("a travelling touch was not called a drag", field<Boolean>(activity, "dragged"))
        assertNotEquals("the block did not move", before, field<Float>(activity, "overlayOffsetX"), 0.01f)
    }

    @Test
    fun aCancelledTouchForgetsTheDrag() {
        val activity = screen()
        notEditing(activity)
        val listener = listener(activity)
        listener.onTouch(null, event(MotionEvent.ACTION_DOWN, 100f, 200f))
        listener.onTouch(null, event(MotionEvent.ACTION_MOVE, 400f, 200f))
        assertTrue(field<Boolean>(activity, "dragged"))

        assertTrue(listener.onTouch(null, event(MotionEvent.ACTION_CANCEL, 400f, 200f)))

        assertFalse("a cancelled touch left the drag standing", field<Boolean>(activity, "dragged"))
    }

    @Test
    fun whileEditingTheBlockDoesNotDrag() {
        val activity = screen()
        setField(activity, "editing", true)

        assertFalse(
            "the editing field handed the touch to the drag handler",
            listener(activity).onTouch(null, event(MotionEvent.ACTION_DOWN, 100f, 200f))
        )
    }

    @Test
    fun aTapWithTheControlsShowingDoesNothing() {
        val activity = screen()
        assertFalse(field<Boolean>(activity, "controlsHidden"))
        val before = status(activity)

        activity.onPreviewTap()

        assertFalse("a tap started a countdown while the controls were showing",
            field<Boolean>(activity, "counting"))
        assertEquals("a stray tap changed the screen", before, status(activity))
    }

    @Test
    fun aTapWithTheControlsHiddenStartsTheCountdown() {
        val activity = screen()
        activity.showControls()
        hide(activity)

        activity.onPreviewTap()

        assertTrue("a tap on the picture did not start the countdown",
            field<Boolean>(activity, "counting"))
    }

    @Test
    fun aTapWhileRecordingStopsTheClip() {
        val activity = screen()
        hide(activity)
        // No camera here: the tap must still take the stop path rather than
        // the countdown, which is what the screen's own order decides.
        setField(activity, "recording", true)

        activity.onPreviewTap()

        assertFalse("a tap during a clip left it recording", field<Boolean>(activity, "recording"))
    }

    @Test
    fun aTapWhileCountingDoesNothing() {
        val activity = screen()
        hide(activity)
        setField(activity, "counting", true)
        val before = status(activity)

        activity.onPreviewTap()

        assertTrue("a tap stopped a countdown that was already running",
            field<Boolean>(activity, "counting"))
        assertEquals(before, status(activity))
    }
}
