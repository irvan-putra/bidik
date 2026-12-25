package com.vanipy.bidik

import android.graphics.Bitmap
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The arms of the strip's arithmetic that answer before there is anything to
 * work on: no source, no size, a frame that cannot be decoded, and a touch
 * that arrives before a clip has been chosen.
 *
 * Each one is a question the view can be asked in that state, and each has a
 * defined answer rather than a crash, which is why they are worth holding.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TrimTimelineArmsTest {

    private class Frames(
        private val frame: Bitmap?,
        private val duration: Long = 6_000L
    ) : FrameSource {
        override fun durationMs(): Long = duration
        override fun frameAt(timeUs: Long, maxWidthPx: Int): Bitmap? = frame
        override fun close() {}
    }

    private fun strip(): TrimTimelineView = TrimTimelineView(ApplicationProvider.getApplicationContext())

    @Suppress("UNCHECKED_CAST")
    private fun thumbsOf(view: TrimTimelineView): HashMap<Int, Bitmap> {
        val f = TrimTimelineView::class.java.getDeclaredField("thumbs")
        f.isAccessible = true
        return f.get(view) as HashMap<Int, Bitmap>
    }

    private fun wideFrame(width: Int = 1_000, height: Int = 160): Bitmap =
        Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)

    @Test
    fun withoutASourceThereAreNoSlots() {
        assertEquals(0, strip().computeSlots(540, 96))
    }

    @Test
    fun withoutASizeThereAreNoSlots() {
        val view = strip()
        view.setSource(Frames(wideFrame()))
        assertEquals(0, view.computeSlots(0, 96))
        assertEquals(0, view.computeSlots(540, 0))
    }

    @Test
    fun aFrameThatCannotBeDecodedLeavesNoSlots() {
        val view = strip()
        view.setSource(Frames(null))
        assertEquals("nothing to measure, so nothing to lay out", 0, view.computeSlots(540, 96))
    }

    @Test
    fun aFirstFrameThatWasAlreadyRecycledIsNotRecycledTwice() {
        val view = strip()
        val frame = wideFrame()
        frame.recycle()
        view.setSource(Frames(frame))
        assertTrue("the strip still lays itself out", view.computeSlots(540, 96) > 0)
    }

    @Test
    fun timeAndPositionAnswerNothingBeforeAClipIsChosen() {
        val view = strip()
        assertEquals(0L, view.timeAtX(100f))
        assertEquals(0f, view.xAtTime(1_000L))
        assertEquals(TrimTimelineView.DRAG_SCRUB, view.dragTargetFor(100f))
    }

    @Test
    fun timeAndPositionAnswerNothingBeforeTheStripHasAWidth() {
        val view = strip()
        view.setSource(Frames(wideFrame()))
        assertEquals("no width yet", 0L, view.timeAtX(100f))
        assertEquals("no width yet", 0f, view.xAtTime(1_000L))
    }

    @Test
    fun aClipWithNoDurationIsRefused() {
        val thrown = try {
            TrimSelection(0L)
            null
        } catch (e: IllegalArgumentException) {
            e
        }
        assertTrue("a clip of no length is not a selection", thrown != null)
        assertTrue("and it says why: ${thrown?.message}", thrown?.message?.contains("positive") == true)
    }

    @Test
    fun settingASpanBeforeAClipIsChosenAnswersNothing() {
        val view = strip()
        view.setSpan(1_000L, 2_000L)
        assertEquals("no clip, so no time", 0L, view.timeAtX(10f))
    }

    @Test
    fun aSourceSetOverARecycledThumbnailLeavesItAlone() {
        val view = strip()
        view.setSource(Frames(wideFrame()))
        val dead = Bitmap.createBitmap(90, 160, Bitmap.Config.ARGB_8888)
        dead.recycle()
        thumbsOf(view)[0] = dead
        view.setSource(Frames(wideFrame()))
        assertTrue("the cache is emptied", thumbsOf(view).isEmpty())
    }

    /**
     * A layout with no size on either side loads nothing.
     *
     * The strip is laid out at zero width when a screen gives it no room yet,
     * and the guard that answers is the difference between a blank strip and a
     * division by a width that does not exist.
     */
    @Test
    fun aLayoutWithNoSizeLoadsNothing() {
        val view = strip()
        val source = Frames(wideFrame())
        view.setSource(source)
        view.layout(0, 0, 540, 96)
        idleUntil { view.loadedSlots() > 0 }
        assertEquals("four slots at the first size", 4, view.loadedSlots())
        val before = view.loadedSlots()
        view.layout(0, 0, 0, 0)
        idleUntil { false }
        assertEquals("a strip with no width keeps what it had", before, view.loadedSlots())
    }

    /**
     * A second size replaces the thumbnails rather than piling on top of them.
     *
     * The post that lands recycles what the cache held before it puts the new
     * frames in. Without that arm the old bitmaps are dropped on the floor and
     * the strip keeps whatever the first size decoded.
     */
    @Test
    fun aSecondSizeReplacesTheThumbnailsItHad() {
        val view = strip()
        view.setSource(Frames(wideFrame()))
        view.layout(0, 0, 540, 96)
        idleUntil { view.loadedSlots() > 0 }
        val first = thumbsOf(view).values.toList()
        assertTrue("the first size decoded something", first.isNotEmpty())

        view.layout(0, 0, 1_080, 192)
        idleUntil { view.loadedSlots() == 4 && thumbsOf(view).values.none { it in first } }

        assertTrue(
            "the thumbnails from the first size are let go",
            first.all { it.isRecycled }
        )
    }

    /**
     * A touch on a strip that sits inside a screen tells that screen to stop
     * intercepting: a scroll view above it would otherwise take the drag.
     *
     * The strip on its own has no parent, so the arm only runs when it is put
     * inside one - which is how the app builds it.
     */
    /** A parent that says whether it was told to stop intercepting. */
    private class WatchingParent(context: android.content.Context) : android.widget.FrameLayout(context) {
        val told: MutableList<Boolean> = ArrayList()

        override fun requestDisallowInterceptTouchEvent(disallowIntercept: Boolean) {
            told.add(disallowIntercept)
            super.requestDisallowInterceptTouchEvent(disallowIntercept)
        }
    }

    @Test
    fun aTouchInsideAScreenStopsItInterceptingTheDrag() {
        val parent = WatchingParent(ApplicationProvider.getApplicationContext())
        val view = strip()
        parent.addView(view, 540, 96)
        view.setSource(Frames(wideFrame()))
        parent.measure(
            android.view.View.MeasureSpec.makeMeasureSpec(540, android.view.View.MeasureSpec.EXACTLY),
            android.view.View.MeasureSpec.makeMeasureSpec(96, android.view.View.MeasureSpec.EXACTLY)
        )
        parent.layout(0, 0, 540, 96)
        idleUntil { view.loadedSlots() > 0 }

        val down = android.view.MotionEvent.obtain(0L, 0L, android.view.MotionEvent.ACTION_DOWN, 100f, 40f, 0)
        view.dispatchTouchEvent(down)
        assertTrue(
            "the screen above the strip is told to stop intercepting the drag: ${parent.told}",
            parent.told.contains(true)
        )
    }

    /** Runs the main looper until the condition holds or ten seconds pass. */
    private fun idleUntil(condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 10_000
        while (!condition() && System.currentTimeMillis() < deadline) {
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            Thread.sleep(10)
        }
    }

    /**
     * A replacement skips a thumbnail that is already gone.
     *
     * The cache can hold a bitmap something else has recycled - the screen
     * hands one back when a take is thrown away - and the post that replaces
     * the cache has to leave that one alone rather than recycle it a second
     * time. The arm is the skip, so the test puts a dead bitmap in the cache
     * and then asks for a new size.
     */
    @Test
    fun aReplacementSkipsAThumbnailThatIsAlreadyGone() {
        val view = strip()
        view.setSource(Frames(wideFrame()))
        view.layout(0, 0, 540, 96)
        idleUntil { view.loadedSlots() > 0 }
        val cache = thumbsOf(view)
        assertTrue("the first size decoded something", cache.isNotEmpty())
        val dead = Bitmap.createBitmap(90, 160, Bitmap.Config.ARGB_8888)
        dead.recycle()
        cache[0] = dead
        val live = cache[1] ?: error("the first size decoded one slot")

        view.layout(0, 0, 1_080, 192)
        idleUntil { view.loadedSlots() == 4 && thumbsOf(view).values.none { it === live } }

        assertTrue("the live thumbnail from the first size is let go", live.isRecycled)
        assertTrue("the dead one is still recycled, not resurrected", dead.isRecycled)
    }
}
