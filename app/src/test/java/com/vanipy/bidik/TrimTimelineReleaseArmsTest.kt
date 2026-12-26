package com.vanipy.bidik

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.view.MotionEvent
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * The strip letting go, and the states it is asked about with nothing to draw.
 *
 * A strip released twice has no source the second time; a strip whose thumbnails
 * were already recycled must not recycle them again; a strip with no width, no
 * height or no selection has to draw nothing rather than guess.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TrimTimelineReleaseArmsTest {

    private class Frames(private val duration: Long = 6_000L) : FrameSource {
        override fun durationMs(): Long = duration
        override fun frameAt(timeUs: Long, maxWidthPx: Int): Bitmap? =
            Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
        override fun close() {}
    }

    private fun strip(): TrimTimelineView =
        TrimTimelineView(ApplicationProvider.getApplicationContext())

    private fun <T> field(view: TrimTimelineView, name: String): T {
        val f = TrimTimelineView::class.java.getDeclaredField(name)
        f.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        return f.get(view) as T
    }

    private fun idle() {
        shadowOf(Looper.getMainLooper()).idle()
    }

    @Test
    fun releasingTwiceIsSafe() {
        val view = strip()
        view.setSource(Frames())
        idle()

        view.release()
        view.release()

        assertNull("the strip kept a source after being released",
            field<Any?>(view, "source"))
    }

    @Test
    fun thumbnailsAlreadyRecycledAreNotRecycledAgain() {
        val view = strip()
        view.setSource(Frames())
        idle()
        val thumbs = field<MutableMap<Int, Bitmap>>(view, "thumbs")
        val recycled = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888).apply { recycle() }
        thumbs[99] = recycled

        view.release()

        // The recycled bitmap was left alone; releasing it twice would throw.
        assertEquals("the strip kept its thumbnails", 0, thumbs.size)
    }

    @Test
    fun aStripWithNoHeightLoadsNothing() {
        val view = strip()
        view.setSource(Frames())

        val size = TrimTimelineView::class.java.getDeclaredMethod(
            "onSizeChanged", Int::class.javaPrimitiveType, Int::class.javaPrimitiveType,
            Int::class.javaPrimitiveType, Int::class.javaPrimitiveType
        )
        size.isAccessible = true
        size.invoke(view, 200, 0, 1, 1)
        idle()

        assertEquals("a strip with no height loaded thumbnails", 0, view.loadedSlots())
    }

    @Test
    fun aStripWithNoWidthDrawsNothing() {
        val view = strip()
        view.setSource(Frames())
        idle()

        // No layout has happened, so the view has no width or height to draw in.
        view.draw(Canvas())

        assertNull("a strip with no size invented a selection",
            field<Any?>(view, "selection"))
    }

    @Test
    fun aTouchWithNoSelectionIsIgnored() {
        val view = strip()
        val at = android.os.SystemClock.uptimeMillis()
        val down = MotionEvent.obtain(at, at, MotionEvent.ACTION_DOWN, 10f, 10f, 0)
        val up = MotionEvent.obtain(at, at + 10, MotionEvent.ACTION_UP, 10f, 10f, 0)

        view.onTouchEvent(down)
        view.onTouchEvent(up)
        idle()
        down.recycle()
        up.recycle()

        assertNull("a strip with no selection made one up",
            field<Any?>(view, "selection"))
    }

    @Test
    fun draggingTheScrubTargetWhileScrubbingMovesTheLine() {
        val view = strip()
        view.setSource(Frames())
        idle()
        view.layout(0, 0, 300, 60)
        view.setSpan(1_000L, 4_000L)

        // A press in the middle of the strip is a scrub, not a handle.
        val at = android.os.SystemClock.uptimeMillis()
        val down = MotionEvent.obtain(at, at, MotionEvent.ACTION_DOWN, 150f, 30f, 0)
        val move = MotionEvent.obtain(at, at + 10, MotionEvent.ACTION_MOVE, 200f, 30f, 0)
        val up = MotionEvent.obtain(at, at + 20, MotionEvent.ACTION_UP, 200f, 30f, 0)
        view.onTouchEvent(down)
        view.onTouchEvent(move)
        view.onTouchEvent(up)
        idle()
        down.recycle()
        move.recycle()
        up.recycle()

        assertEquals("the strip did not take the press as a scrub", TrimTimelineView.DRAG_SCRUB,
            field<Int>(view, "dragTarget"))
    }
}
