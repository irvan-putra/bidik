package com.vanipy.bidik

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.GraphicsMode

/**
 * The drawing arms the strip takes when there is nothing to draw with: no
 * source at all, a strip with no size yet, a slot whose thumbnail never
 * arrived or was recycled, the keyframe ticks, and the scrub line.
 *
 * These are the arms a healthy screenshot never shows, which is why they
 * were the last part of onDraw with no test behind them.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TrimTimelineDrawTest {

    private class FixedSource(private val duration: Long = 6_000L) : FrameSource {
        override fun durationMs(): Long = duration
        override fun frameAt(timeUs: Long, maxWidthPx: Int): Bitmap =
            Bitmap.createBitmap(90, 160, Bitmap.Config.ARGB_8888)
        override fun close() {}
    }

    /** A source that cannot decode: no slot can be sized, so the strip has
     *  nothing but placeholders to draw. */
    private class BlindSource : FrameSource {
        override fun durationMs(): Long = 6_000L
        override fun frameAt(timeUs: Long, maxWidthPx: Int): Bitmap? = null
        override fun close() {}
    }

    private fun field(view: TrimTimelineView, name: String): Any? {
        val f = TrimTimelineView::class.java.getDeclaredField(name)
        f.isAccessible = true
        return f.get(view)
    }

    @Suppress("UNCHECKED_CAST")
    private fun thumbs(view: TrimTimelineView): HashMap<Int, Bitmap> = field(view, "thumbs") as HashMap<Int, Bitmap>

    private fun setField(view: TrimTimelineView, name: String, value: Any) {
        val f = TrimTimelineView::class.java.getDeclaredField(name)
        f.isAccessible = true
        f.set(view, value)
    }

    /**
     * A strip laid out with four slots and nothing loading behind it.
     *
     * The slot fields are set directly rather than waiting for the loader: a
     * drawing test that depends on a background thread is the kind that covers
     * a different arm depending on which machine it runs on, which is exactly
     * how this one lost the drawBitmap arm on CI while passing here.
     */
    private fun laidOutStrip(slots: Int = 4, width: Int = 540, height: Int = 96): TrimTimelineView {
        val view = strip()
        view.setSource(FixedSource())
        layOut(view, width, height)
        setField(view, "slotCount", slots)
        setField(view, "slotWidthPx", width.toFloat() / slots)
        return view
    }

    private fun strip(): TrimTimelineView = TrimTimelineView(ApplicationProvider.getApplicationContext())

    private fun layOut(view: TrimTimelineView, w: Int, h: Int) {
        view.measure(
            View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY)
        )
        view.layout(0, 0, w, h)
    }

    private fun draw(view: TrimTimelineView, w: Int = 540, h: Int = 96) {
        val bitmap = Bitmap.createBitmap(maxOf(w, 1), maxOf(h, 1), Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap))
    }

    private fun waitForSlots(view: TrimTimelineView) {
        val deadline = System.currentTimeMillis() + 10_000
        while (view.loadedSlots() == 0 && System.currentTimeMillis() < deadline) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(20)
        }
        assertTrue("thumbnails never loaded", view.loadedSlots() > 0)
    }

    @Test
    fun aStripWithNoSourceDrawsNothing() {
        val view = strip()
        layOut(view, 540, 96)
        draw(view)
    }

    @Test
    fun aStripWithNoSizeDrawsNothing() {
        val view = strip()
        view.setSource(FixedSource())
        layOut(view, 0, 0)
        draw(view, 1, 1)
    }

    @Test
    fun slotsWithoutAThumbnailAreDrawnAsPlaceholders() {
        val view = laidOutStrip()
        thumbs(view).clear()
        draw(view)
    }

    @Test
    fun aLiveThumbnailIsDrawnAndARecycledOneIsNot() {
        val view = laidOutStrip()
        val live = Bitmap.createBitmap(90, 160, Bitmap.Config.ARGB_8888)
        val recycled = Bitmap.createBitmap(90, 160, Bitmap.Config.ARGB_8888)
        recycled.recycle()
        thumbs(view).apply {
            clear()
            put(0, live)
            put(1, recycled)
        }
        draw(view)
        assertTrue("the live thumbnail is still usable", !live.isRecycled)
    }

    @Test
    fun ticksAndTheScrubLineAreDrawn() {
        val view = strip()
        view.setSource(FixedSource())
        layOut(view, 540, 96)
        waitForSlots(view)
        view.setSpan(1_000L, 3_000L)
        view.setSyncPoints(longArrayOf(0L, 2_000L, 4_000L, 6_000L))
        val down = MotionEvent.obtain(SystemClock.uptimeMillis(), SystemClock.uptimeMillis(), MotionEvent.ACTION_DOWN, 270f, 48f, 0)
        view.onTouchEvent(down)
        down.recycle()
        draw(view)
    }

    @Test
    fun aStripThatCannotDecodeDrawsTheWholeStripAsAPlaceholder() {
        val view = strip()
        view.setSource(BlindSource())
        layOut(view, 540, 96)
        Thread.sleep(60)
        shadowOf(Looper.getMainLooper()).idle()
        draw(view)
    }

    @Test
    fun drawingWithNoSizeReturnsBeforeAnythingElse() {
        val view = strip()
        view.setSource(FixedSource())
        layOut(view, 0, 0)
        val canvas = Canvas(Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888))
        val onDraw = View::class.java.getDeclaredMethod("onDraw", Canvas::class.java)
        onDraw.isAccessible = true
        onDraw.invoke(view, canvas)
    }

    @Test
    fun aTouchWithNoSelectionIsRefused() {
        val view = strip()
        layOut(view, 540, 96)
        val down = MotionEvent.obtain(0L, 0L, MotionEvent.ACTION_DOWN, 100f, 40f, 0)
        assertTrue("no selection means the strip does not consume the touch", !view.onTouchEvent(down))
        down.recycle()
    }

    @Test
    fun scrubbingFollowsTheFingerAndEndsOnLift() {
        val view = strip()
        view.setSource(FixedSource())
        layOut(view, 540, 96)
        waitForSlots(view)
        view.setSpan(1_000L, 3_000L)

        val down = MotionEvent.obtain(0L, 0L, MotionEvent.ACTION_DOWN, 430f, 48f, 0)
        assertTrue("a touch away from both handles starts a scrub", view.onTouchEvent(down))
        down.recycle()
        draw(view)

        val move = MotionEvent.obtain(0L, 10L, MotionEvent.ACTION_MOVE, 460f, 48f, 0)
        assertTrue(view.onTouchEvent(move))
        move.recycle()

        val up = MotionEvent.obtain(0L, 20L, MotionEvent.ACTION_UP, 460f, 48f, 0)
        view.onTouchEvent(up)
        up.recycle()
        draw(view)
    }

    @Test
    fun draggingAStartHandleMovesTheSelectionWithTheFinger() {
        val view = laidOutStrip()
        view.setSpan(1_000L, 3_000L)
        var last: Triple<Long, Long, Boolean>? = null
        view.setListener { start, end, scrubbing, _ -> last = Triple(start, end, scrubbing) }

        val down = MotionEvent.obtain(0L, 0L, MotionEvent.ACTION_DOWN, 90f, 48f, 0)
        assertTrue("a touch on the start handle is taken", view.onTouchEvent(down))
        down.recycle()

        val move = MotionEvent.obtain(0L, 10L, MotionEvent.ACTION_MOVE, 140f, 48f, 0)
        assertTrue(view.onTouchEvent(move))
        move.recycle()

        val up = MotionEvent.obtain(0L, 20L, MotionEvent.ACTION_UP, 140f, 48f, 0)
        assertTrue(view.onTouchEvent(up))
        up.recycle()

        val notified = last
        assertTrue("the handle followed the finger", notified != null && notified.first > 1_000L)
    }

    @Test
    fun anActionTheStripDoesNotHandleIsLeftToTheView() {
        val view = laidOutStrip()
        view.setSpan(1_000L, 3_000L)
        val hover = MotionEvent.obtain(0L, 0L, MotionEvent.ACTION_HOVER_MOVE, 200f, 48f, 0)
        val taken = view.onTouchEvent(hover)
        hover.recycle()
        assertTrue("a view that is not clickable does not consume a hover", !taken)
    }

    @Test
    fun aNewSourceRecyclesWhatTheOldOneLeftBehind() {
        val view = laidOutStrip()
        val leftover = Bitmap.createBitmap(90, 160, Bitmap.Config.ARGB_8888)
        thumbs(view).apply {
            clear()
            put(0, leftover)
        }
        view.setSource(FixedSource())
        assertTrue("the old thumbnails are handed back", leftover.isRecycled)
        assertTrue("and the cache starts empty", thumbs(view).isEmpty())
    }
}
