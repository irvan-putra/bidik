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
/**
 * How long a wait gives the strip's background load to land.
 *
 * These waits assert that a load finished, not how fast it finished: the work
 * runs on an executor the test cannot drive, so on a loaded machine the only
 * honest deadline is a generous one. A tight deadline turns a slow runner into
 * a failure that reads like a hang.
 */
private const val WAIT_MS = 30_000L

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

        val deadline = System.currentTimeMillis() + WAIT_MS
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
        val deadline = System.currentTimeMillis() + WAIT_MS
        while (System.currentTimeMillis() < deadline) {
            Thread.sleep(10)
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            if (field<Int>(view, "slotCount") > 0) break
        }

        assertTrue("the strip loaded nothing", field<Int>(view, "slotCount") > 0)
    }

    /**
     * A load overtaken while its last frame is being decoded: the loop has
     * already checked the generation, so the check after it is what sees the
     * change and throws away what was decoded.
     */
    @Test
    fun aLoadOvertakenOnItsLastFrameThrowsWhatItDecodedAway() {
        val probe = ProbeFrames(wideFrame())
        val view = strip()
        view.setSource(probe)
        view.layout(0, 0, 540, 96)
        val slots = view.computeSlots(540, 96)
        // One call for the size question here, one more inside the thread, then
        // one per slot: the last frame the thread decodes is the last call.
        probe.blockOn = 2 + slots

        sizeChanged(view, 540, 96, 0, 0)
        assertTrue("the load never reached its last frame",
            probe.blocked.await(WAIT_MS, java.util.concurrent.TimeUnit.MILLISECONDS))
        sizeChanged(view, 320, 96, 540, 96)
        probe.release.countDown()

        val deadline = System.currentTimeMillis() + WAIT_MS
        while (System.currentTimeMillis() < deadline) {
            Thread.sleep(10)
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            if (field<Int>(view, "slotCount") > 0) break
        }
        assertTrue("the overtaken load kept a thumbnail",
            field<HashMap<Int, Bitmap>>(view, "thumbs").values.none { !it.isRecycled })
    }

    /**
     * A load that finished before the size changed again: its thumbnails are
     * already posted, and the post has to notice they are stale.
     */
    @Test
    fun aLoadThatFinishedBeforeTheSizeChangedKeepsNothing() {
        val probe = ProbeFrames(wideFrame())
        val view = strip()
        view.setSource(probe)
        view.layout(0, 0, 540, 96)
        val slots = view.computeSlots(540, 96)
        probe.expectCalls(2 + slots)

        sizeChanged(view, 540, 96, 0, 0)
        // Wait for the count, not for a latch that fires on one exact value: a
        // layout before this line can start a load of its own, so the count can
        // pass the expected number between two reads rather than land on it.
        val wanted = 2 + slots
        val deadline = System.currentTimeMillis() + WAIT_MS
        while (probe.callsSoFar < wanted && System.currentTimeMillis() < deadline) {
            Thread.sleep(10)
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
        }
        assertTrue(
            "the load never finished its frames: wanted $wanted frame reads, " +
                "saw ${probe.callsSoFar} in ${WAIT_MS / 1000}s",
            probe.callsSoFar >= wanted
        )
        // The post is queued on this thread's looper, which Robolectric leaves
        // paused, so the size can change before the post runs.
        sizeChanged(view, 320, 96, 540, 96)
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()

        assertTrue("the stale load kept a thumbnail",
            field<HashMap<Int, Bitmap>>(view, "thumbs").values.none { !it.isRecycled })
    }

    /** A live thumbnail the strip already holds is recycled when a load lands. */
    @Test
    fun aLiveThumbnailIsRecycledWhenTheNextLoadLands() {
        val view = strip()
        view.setSource(Frames(wideFrame()))
        view.layout(0, 0, 540, 96)
        val held = Bitmap.createBitmap(10, 10, Bitmap.Config.ARGB_8888)
        field<HashMap<Int, Bitmap>>(view, "thumbs")[0] = held

        sizeChanged(view, 540, 96, 0, 0)
        val deadline = System.currentTimeMillis() + WAIT_MS
        while (System.currentTimeMillis() < deadline) {
            Thread.sleep(10)
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            if (field<Int>(view, "slotCount") > 0) break
        }

        assertTrue("the thumbnail the strip held was not let go", held.isRecycled)
    }

    /** A frame source that can block on a chosen frame and counts its calls. */
    private class ProbeFrames(private val frame: Bitmap) : FrameSource {
        private val calls = java.util.concurrent.atomic.AtomicInteger(0)
        val blocked = java.util.concurrent.CountDownLatch(1)
        val release = java.util.concurrent.CountDownLatch(1)
        var blockOn = -1
        private var expected = -1
        val allRead = java.util.concurrent.CountDownLatch(1)

        fun expectCalls(count: Int) {
            expected = count
        }

        /** How many frames the strip has asked for, for a failure that names the gap. */
        val callsSoFar: Int get() = calls.get()

        override fun durationMs(): Long = 6_000L

        override fun frameAt(timeUs: Long, maxWidthPx: Int): Bitmap? {
            val n = calls.incrementAndGet()
            if (n == blockOn) {
                blocked.countDown()
                release.await(WAIT_MS, java.util.concurrent.TimeUnit.MILLISECONDS)
            }
            if (n == expected) allRead.countDown()
            return frame
        }

        override fun close() {}
    }
}
