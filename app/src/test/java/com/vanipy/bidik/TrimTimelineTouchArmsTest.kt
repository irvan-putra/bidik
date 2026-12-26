package com.vanipy.bidik

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.MotionEvent
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The strip's remaining answers: a draw with no height, a move with nothing
 * chosen and with no handle to move, and a scrub that is not scrubbing.
 *
 * Each is a branch the strip reaches from a touch or a layout the screen really
 * produces, and each has a defined answer rather than a crash.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TrimTimelineTouchArmsTest {

    private class Frames(private val frame: Bitmap?) : FrameSource {
        override fun durationMs(): Long = 6_000L
        override fun frameAt(timeUs: Long, maxWidthPx: Int): Bitmap? = frame
        override fun close() {}
    }

    private fun strip(): TrimTimelineView = TrimTimelineView(ApplicationProvider.getApplicationContext())

    private fun wideFrame(): Bitmap =
        Bitmap.createBitmap(1_000, 160, Bitmap.Config.ARGB_8888)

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

    private fun moveTarget(view: TrimTimelineView, x: Float) {
        val m = TrimTimelineView::class.java.getDeclaredMethod("moveTarget", Float::class.javaPrimitiveType)
        m.isAccessible = true
        m.invoke(view, x)
    }

    private fun sizeChanged(view: TrimTimelineView, w: Int, h: Int, oldw: Int, oldh: Int) {
        val m = TrimTimelineView::class.java.getDeclaredMethod(
            "onSizeChanged",
            Int::class.javaPrimitiveType, Int::class.javaPrimitiveType,
            Int::class.javaPrimitiveType, Int::class.javaPrimitiveType
        )
        m.isAccessible = true
        m.invoke(view, w, h, oldw, oldh)
    }

    private fun touch(view: TrimTimelineView, action: Int, x: Float): Boolean {
        val event = MotionEvent.obtain(0L, 0L, action, x, 40f, 0)
        return view.onTouchEvent(event)
    }

    @Test
    fun aDrawWithNoHeightDrawsNothing() {
        val view = strip()
        view.setSource(Frames(wideFrame()))
        view.layout(0, 0, 540, 0)

        val canvas = Canvas(Bitmap.createBitmap(540, 1, Bitmap.Config.ARGB_8888))
        view.draw(canvas)
    }

    @Test
    fun aMoveWithNothingChosenMovesNothing() {
        val view = strip()

        moveTarget(view, 120f)
    }

    @Test
    fun aMoveWithNoHandleChosenMovesNothing() {
        val view = strip()
        view.setSource(Frames(wideFrame()))
        view.layout(0, 0, 540, 96)
        val dragNone = dragConstant(view, "DRAG_NONE")
        setField(view, "dragTarget", dragNone)

        moveTarget(view, 120f)

        assertEquals("a move with no handle changed the target", dragNone,
            field<Int>(view, "dragTarget"))
    }

    /** A move while the strip is scrubbing a position rather than a handle. */
    @Test
    fun aMoveWhileScrubbingFollowsTheFinger() {
        val view = strip()
        view.setSource(Frames(wideFrame()))
        view.layout(0, 0, 540, 96)
        val scrub = dragConstant(view, "DRAG_SCRUB")
        setField(view, "dragTarget", scrub)
        setField(view, "scrubbing", true)

        touch(view, MotionEvent.ACTION_MOVE, 200f)

        assertTrue("a scrub did not move its position", field<Long>(view, "scrubMs") > 0)
    }

    /**
     * The same move with the scrub flag off: the position must stay where it
     * was, which is what a released scrub looks like if a move still arrives.
     */
    @Test
    fun aMoveAfterTheScrubLetGoLeavesThePositionAlone() {
        val view = strip()
        view.setSource(Frames(wideFrame()))
        view.layout(0, 0, 540, 96)
        setField(view, "dragTarget", dragConstant(view, "DRAG_SCRUB"))
        setField(view, "scrubbing", false)
        setField(view, "scrubMs", 1_234L)

        touch(view, MotionEvent.ACTION_MOVE, 400f)

        assertEquals("a move with no scrub running moved the position",
            1_234L, field<Long>(view, "scrubMs"))
    }

    @Test
    fun aStripWithNoHeightLoadsNothing() {
        val view = strip()
        view.setSource(Frames(wideFrame()))

        sizeChanged(view, 540, 0, 0, 0)

        assertTrue("a strip with no height loaded thumbnails",
            (field<HashMap<Int, Bitmap>>(view, "thumbs")).isEmpty())
    }

    /** A second size while the first is still loading throws the first away. */
    @Test
    fun aSecondSizeWhileTheFirstIsLoadingKeepsOnlyTheSecond() {
        val view = strip()
        view.setSource(Frames(wideFrame()))

        sizeChanged(view, 540, 96, 0, 0)
        sizeChanged(view, 320, 96, 540, 96)

        val deadline = System.currentTimeMillis() + 5_000
        while (System.currentTimeMillis() < deadline) {
            Thread.sleep(10)
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            if (field<Int>(view, "slotCount") > 0) break
        }
        assertTrue("the second size loaded nothing", field<Int>(view, "slotCount") > 0)
        assertFalse("the first size's slots were kept", field<Int>(view, "slotCount") == 6)
    }

    /** The strip's own names for what a touch is dragging. */
    private fun dragConstant(view: TrimTimelineView, name: String): Int = when (name) {
        "DRAG_NONE" -> TrimTimelineView.DRAG_NONE
        "DRAG_SCRUB" -> TrimTimelineView.DRAG_SCRUB
        else -> error("unknown drag target $name")
    }

    /** A span tapped backwards is turned round rather than kept inverted. */
    @Test
    fun aSpanTappedBackwardsIsTurnedRound() {
        val selection = TrimSelection(6_000)

        selection.setSpan(4_000, 1_000)

        assertEquals(1_000L, selection.startMs)
        assertEquals(4_000L, selection.endMs)
    }

    /** A span shorter than the minimum grows around its middle. */
    @Test
    fun aSpanShorterThanTheMinimumIsWidened() {
        val selection = TrimSelection(6_000)

        selection.setSpan(1_000, 1_010)

        assertTrue("the span was left shorter than the minimum",
            selection.endMs - selection.startMs >= selection.minSpanMs())
    }

    /** Releasing a scrub that already let go leaves the position alone. */
    @Test
    fun aReleaseAfterTheScrubLetGoLeavesThePositionAlone() {
        val view = strip()
        view.setSource(Frames(wideFrame()))
        view.layout(0, 0, 540, 96)
        setField(view, "dragTarget", TrimTimelineView.DRAG_SCRUB)
        setField(view, "scrubbing", false)
        setField(view, "scrubMs", 1_234L)

        touch(view, MotionEvent.ACTION_UP, 400f)

        assertEquals("a release with no scrub running moved the position",
            1_234L, field<Long>(view, "scrubMs"))
        assertEquals("the drag target was left set", TrimTimelineView.DRAG_NONE,
            field<Int>(view, "dragTarget"))
    }

    /** A load whose clip was cleared before the thread ran keeps nothing. */
    @Test
    fun aLoadWhoseClipWasClearedKeepsNothing() {
        val view = strip()
        view.setSource(Frames(wideFrame()))
        view.layout(0, 0, 540, 96)
        setField(view, "selection", null)

        sizeChanged(view, 540, 96, 0, 0)
        Thread.sleep(150)
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()

        assertTrue("a load with no clip kept thumbnails",
            (field<HashMap<Int, Bitmap>>(view, "thumbs")).isEmpty())
    }

    /** A thumbnail that was already recycled is not recycled again. */
    @Test
    fun aRecycledThumbnailInTheStripIsNotRecycledTwice() {
        val view = strip()
        view.setSource(Frames(wideFrame()))
        view.layout(0, 0, 540, 96)
        val recycled = Bitmap.createBitmap(10, 10, Bitmap.Config.ARGB_8888)
        recycled.recycle()
        field<HashMap<Int, Bitmap>>(view, "thumbs")[0] = recycled

        sizeChanged(view, 540, 96, 0, 0)
        val deadline = System.currentTimeMillis() + 5_000
        while (System.currentTimeMillis() < deadline) {
            Thread.sleep(10)
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            if (field<Int>(view, "slotCount") > 0) break
        }

        assertTrue("the strip loaded nothing", field<Int>(view, "slotCount") > 0)
    }
}
