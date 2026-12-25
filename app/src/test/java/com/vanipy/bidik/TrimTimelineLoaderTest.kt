package com.vanipy.bidik

import android.graphics.Bitmap
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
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
        val handed: MutableList<Bitmap> = Collections.synchronizedList(ArrayList())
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
        // The ordering is held still at both ends. The loader is held on its
        // last frame, so nothing is queued while the test gets ready; the gate
        // is opened, and the test waits for the post to be queued before
        // releasing. The release therefore always happens after the post exists
        // and before it runs, which is the arm where the thread finished but
        // the screen moved on before its thumbnails could be shown.
        val source = GatedSource(blockOnCall = 5)
        val view = strip()
        view.setSource(source)
        val main = shadowOf(Looper.getMainLooper())
        main.idle()
        layOut(view, 540, 96)

        assertTrue("the loader reached its last frame", source.reachedBlock.await(10, TimeUnit.SECONDS))
        main.idle()
        source.openTheGate()

        // Wait for the post to be in the queue, without running it. The busy
        // flag is not evidence - a paused looper can look idle between two
        // tasks - so ask the queue itself what it is holding.
        val deadline = System.currentTimeMillis() + 10_000
        while (main.nextScheduledTaskTime == java.time.Duration.ZERO &&
            System.currentTimeMillis() < deadline
        ) {
            Thread.sleep(5)
        }
        assertTrue(
            "the loader queued its post",
            main.nextScheduledTaskTime != java.time.Duration.ZERO
        )

        view.release()
        main.idle()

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
