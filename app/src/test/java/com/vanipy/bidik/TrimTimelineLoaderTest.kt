package com.vanipy.bidik

import android.graphics.Bitmap
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * The thumbnail loader, including the arms where the screen moves on while
 * it is still loading: a release, or a second layout, that overtakes the
 * thread.
 *
 * The ordering is not left to luck. The source blocks inside the frame call
 * it is told to block on, the test changes the generation while it is held
 * there, and only then does the test let it go - so the thread meets a
 * generation that has already moved, every run, in the same place. The main
 * looper is paused, so the post the thread makes cannot run until the test
 * idles it, which is what makes the last arm provable too.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TrimTimelineLoaderTest {

    /**
     * A source that hands out 1000x160 frames - four slots across a 540px
     * strip - and can be told to block or answer null on a given call.
     * Call 1 is computeSlots' probe; calls 2 and up are the loader's slots.
     */
    private class GatedSource(
        private val blockOnCall: Int = -1,
        private val nullOnCall: Int = -1,
        private val frameWidth: Int = 1_000,
        private val frameHeight: Int = 160
    ) : FrameSource {
        private val lock = Any()
        private val gate = CountDownLatch(1)
        val reachedBlock = CountDownLatch(1)
        // Written by the loader thread and read by the test while it runs, so it is a
        // copy-on-write list: a synchronized list is safe for a single add, but the
        // test walks it with `all`, and walking it while the thread appends is the
        // ConcurrentModificationException this test hit on the runner.
        val handed: MutableList<Bitmap> = java.util.concurrent.CopyOnWriteArrayList()
        @Volatile
        var calls = 0
            private set
        @Volatile
        var closed = false
            private set

        override fun durationMs(): Long = 6_000L

        override fun frameAt(timeUs: Long, maxWidthPx: Int): Bitmap? {
            val index = synchronized(lock) { ++calls }
            if (index == blockOnCall) {
                reachedBlock.countDown()
                gate.await()
            }
            if (index == nullOnCall) return null
            val bmp = Bitmap.createBitmap(frameWidth, frameHeight, Bitmap.Config.ARGB_8888)
            handed.add(bmp)
            return bmp
        }

        fun openTheGate() {
            gate.countDown()
        }

        override fun close() {
            closed = true
        }
    }

    private fun strip(): TrimTimelineView = TrimTimelineView(ApplicationProvider.getApplicationContext())

    private fun layOut(view: TrimTimelineView, w: Int, h: Int) {
        view.measure(
            android.view.View.MeasureSpec.makeMeasureSpec(w, android.view.View.MeasureSpec.EXACTLY),
            android.view.View.MeasureSpec.makeMeasureSpec(h, android.view.View.MeasureSpec.EXACTLY)
        )
        view.layout(0, 0, w, h)
    }

    /** Waits for a condition the test states, never for a fixed time. */
    private fun until(what: String, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 10_000
        while (!condition() && System.currentTimeMillis() < deadline) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(10)
        }
        assertTrue(what, condition())
    }

    @Test
    fun aReleaseWhileTheThreadIsMidLoopStopsIt() {
        val source = GatedSource(blockOnCall = 2)
        val view = strip()
        view.setSource(source)
        layOut(view, 540, 96)

        assertTrue("the loader reached the second frame", source.reachedBlock.await(10, TimeUnit.SECONDS))
        view.release()
        source.openTheGate()

        until("the thread stopped handing out frames") { source.calls == 2 }
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals("nothing landed in the cache", 0, view.loadedSlots())
    }

    @Test
    fun aReleaseAfterTheLoopHandsBackEveryThumbnailItDecoded() {
        val source = GatedSource(blockOnCall = 5)
        val view = strip()
        view.setSource(source)
        layOut(view, 540, 96)

        assertTrue("the loader reached the last frame", source.reachedBlock.await(10, TimeUnit.SECONDS))
        view.release()
        source.openTheGate()

        until("every decoded thumbnail is recycled") {
            source.handed.isNotEmpty() && source.handed.all { it.isRecycled }
        }
        assertEquals("and nothing landed in the cache", 0, view.loadedSlots())
    }

    @Test
    fun aReleaseBeforeThePostRunsHandsBackWhatTheThreadLoaded() {
        // Both ends are held, and neither by timing. The loader hands its post
        // to the test instead of to the looper, so the test knows the post
        // exists before it moves the generation, and knows the thread has
        // finished its own stale check because the post only arrives after it.
        // Two earlier versions of this test raced the clock here - one polled
        // the looper's busy flag, the next polled its queue - and both were
        // observably wrong on the runner (runs 51758734781 and 51779537562).
        val source = GatedSource(blockOnCall = 5)
        val view = strip()
        view.setSource(source)
        val posted = java.util.concurrent.LinkedBlockingQueue<Runnable>()
        view.postToMain = { queued ->
            posted.offer(queued)
            true
        }
        layOut(view, 540, 96)

        assertTrue("the loader reached its last frame", source.reachedBlock.await(10, TimeUnit.SECONDS))
        source.openTheGate()

        val post = posted.poll(10, TimeUnit.SECONDS)
        assertNotNull("the loader handed over its post", post)
        view.release()
        post!!.run()

        assertTrue("the queued thumbnails are recycled", source.handed.all { it.isRecycled })
        assertEquals("and the cache stays empty", 0, view.loadedSlots())
    }

    @Test
    fun aSlotThatCannotBeDecodedIsSkippedAndTheRestLand() {
        val source = GatedSource(nullOnCall = 3)
        val view = strip()
        view.setSource(source)
        layOut(view, 540, 96)

        until("the loader finished") { view.loadedSlots() > 0 }
        assertEquals("four slots across the strip", 4, view.loadedSlots())
        assertEquals("the probe frame plus three decoded slots were handed out", 4, source.handed.size)
    }

    @Test
    fun aSecondLayoutWithTheSameSizeLoadsNothing() {
        val source = GatedSource()
        val view = strip()
        view.setSource(source)
        layOut(view, 540, 96)
        until("the loader finished") { view.loadedSlots() > 0 }
        val callsAfterFirstLoad = source.calls

        layOut(view, 540, 96)

        // The strip has no same-size guard to fall back on any more: Android
        // only reports a size change when the size changed, so this asserts
        // the framework's contract as the strip relies on it rather than an
        // early return of our own.
        assertEquals("the same size asks for nothing", callsAfterFirstLoad, source.calls)
        assertEquals(4, view.loadedSlots())
    }

    @Test
    fun aLayoutWithNoSizeLoadsNothing() {
        val source = GatedSource()
        val view = strip()
        view.setSource(source)
        layOut(view, 0, 0)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals("there is nothing to fill", 0, view.loadedSlots())
        assertEquals("and no frame was asked for", 0, source.calls)
    }
}
