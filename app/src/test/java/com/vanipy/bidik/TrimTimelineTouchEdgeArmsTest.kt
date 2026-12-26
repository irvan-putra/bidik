package com.vanipy.bidik

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * The strip's touch edges: a scrub that never started, a scrub that ends, a move
 * with no selection, and a move target that is neither handle.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TrimTimelineTouchEdgeArmsTest {

    private class Frames : FrameSource {
        override fun durationMs(): Long = 6_000L
        override fun frameAt(timeUs: Long, maxWidthPx: Int): Bitmap? =
            Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
        override fun close() {}
    }

    private fun strip(): TrimTimelineView =
        TrimTimelineView(ApplicationProvider.getApplicationContext()).apply {
            setSource(Frames())
            layout(0, 0, 300, 60)
            setSpan(1_000L, 4_000L)
        }

    private fun <T> field(view: TrimTimelineView, name: String): T {
        val f = TrimTimelineView::class.java.getDeclaredField(name)
        f.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        return f.get(view) as T
    }

    private fun setField(view: TrimTimelineView, name: String, value: Any?) {
        val f = TrimTimelineView::class.java.getDeclaredField(name)
        f.isAccessible = true
        f.set(view, value)
    }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    private fun event(action: Int, x: Float): MotionEvent {
        val at = SystemClock.uptimeMillis()
        return MotionEvent.obtain(at, at, action, x, 30f, 0)
    }

    @Test
    fun aScrubTargetThatIsNotScrubbingKeepsTheLineWhereItWas() {
        val view = strip()
        idle()
        setField(view, "dragTarget", TrimTimelineView.DRAG_SCRUB)
        setField(view, "scrubbing", false)
        val before = field<Long>(view, "scrubMs")

        val move = event(MotionEvent.ACTION_MOVE, 200f)
        view.onTouchEvent(move)
        idle()
        move.recycle()

        assertEquals("a move that was not scrubbing moved the line", before,
            field<Long>(view, "scrubMs"))
    }

    @Test
    fun aScrubEndsWhenTheFingerComesUp() {
        val view = strip()
        idle()
        setField(view, "dragTarget", TrimTimelineView.DRAG_SCRUB)
        setField(view, "scrubbing", true)

        val up = event(MotionEvent.ACTION_UP, 200f)
        view.onTouchEvent(up)
        idle()
        up.recycle()

        assertFalse("the strip kept scrubbing after the finger came up",
            field<Boolean>(view, "scrubbing"))
        assertEquals("the strip kept a drag target after the finger came up",
            TrimTimelineView.DRAG_NONE, field<Int>(view, "dragTarget"))
    }

    @Test
    fun aMoveWithNoSelectionDoesNothing() {
        val view = strip()
        idle()
        setField(view, "selection", null)
        setField(view, "dragTarget", TrimTimelineView.DRAG_START)
        val move = TrimTimelineView::class.java.getDeclaredMethod("moveTarget", Float::class.javaPrimitiveType)
        move.isAccessible = true

        move.invoke(view, 200f)

        assertEquals("a strip with no selection invented a drag target",
            TrimTimelineView.DRAG_START, field<Int>(view, "dragTarget"))
    }

    @Test
    fun aMoveTargetThatIsNeitherHandleMovesNothing() {
        val view = strip()
        idle()
        val selection = field<TrimSelection>(view, "selection")
        val start = selection.startMs
        val end = selection.endMs
        setField(view, "dragTarget", TrimTimelineView.DRAG_NONE)
        val move = TrimTimelineView::class.java.getDeclaredMethod("moveTarget", Float::class.javaPrimitiveType)
        move.isAccessible = true

        move.invoke(view, 200f)

        assertEquals("a target that is neither handle moved the start", start,
            selection.startMs)
        assertEquals("a target that is neither handle moved the end", end,
            selection.endMs)
    }

    @Test
    fun aScrubTargetWithNothingScrubbingEndsQuietly() {
        val view = strip()
        idle()
        setField(view, "dragTarget", TrimTimelineView.DRAG_SCRUB)
        setField(view, "scrubbing", false)

        val up = event(MotionEvent.ACTION_UP, 200f)
        view.onTouchEvent(up)
        idle()
        up.recycle()

        assertEquals("the strip kept a drag target after a scrub that never started",
            TrimTimelineView.DRAG_NONE, field<Int>(view, "dragTarget"))
    }

    @Test
    fun aStripWithNoHeightDrawsNothing() {
        val view = strip()
        idle()
        view.layout(0, 0, 300, 0)

        // Nothing a draw does can load a thumbnail, so the count after the draw
        // has to be the count before it. Comparing against zero instead would be
        // a statement about what this test's setup happened to load, not about
        // the draw.
        val before = view.loadedSlots()
        view.draw(Canvas())

        assertEquals("a strip with no height drew thumbnails", before, view.loadedSlots())
    }
}
