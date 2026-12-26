package com.vanipy.bidik

import android.graphics.Bitmap
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * A load handed a generation that is already stale.
 *
 * That is the state a person reaches by opening another recording while the strip
 * is still loading: the load finishes for a source that is no longer the strip's,
 * and what it decoded is recycled instead of shown against the wrong recording.
 * Handing the load a stale generation is how the two arms are reached without
 * racing two threads.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TrimTimelineLoadRaceTest {

    private class Frames : FrameSource {
        override fun durationMs(): Long = 6_000L
        override fun frameAt(timeUs: Long, maxWidthPx: Int): Bitmap? =
            Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
        override fun close() {}
    }

    private fun strip(): TrimTimelineView =
        TrimTimelineView(ApplicationProvider.getApplicationContext()).apply {
            setSource(Frames())
        }

    private fun bumpGeneration(view: TrimTimelineView) {
        val f = TrimTimelineView::class.java.getDeclaredField("loadGeneration")
        f.isAccessible = true
        f.set(view, (f.get(view) as Int) + 1)
    }

    private fun generation(view: TrimTimelineView): Int {
        val f = TrimTimelineView::class.java.getDeclaredField("loadGeneration")
        f.isAccessible = true
        return f.get(view) as Int
    }

    @Test
    fun aLoadThatStartsStaleDecodesNothing() {
        val view = strip()
        val stale = generation(view) - 1

        view.loadThumbs(Frames(), 300, 60, stale)
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals("a load that started stale still showed thumbnails", 0,
            view.loadedSlots())
    }

    @Test
    fun aLoadOvertakenOnItsLastFrameRecyclesWhatItDecoded() {
        val view = strip()
        val gen = generation(view)
        val slots = view.computeSlots(300, 60)
        assertTrue("the strip had no slots to fill", slots > 0)
        var calls = 0

        // Overtaken while the last slot is decoding: the loop's own check has
        // already passed for that slot, so the check after the loop is what
        // catches it. The generation is bumped the way a resize bumps it;
        // onSizeChanged is not used because it also starts the replacement
        // load, whose own thumbnails would hide this arm.
        //
        // One bitmap for every slot, which is what a source handing out a
        // cached frame does: the second entry is already recycled by the time
        // the loop reaches it, so the recycle has to skip it rather than
        // recycle it twice.
        val shared = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
        val frames = object : FrameSource {
            override fun durationMs(): Long = 6_000L
            override fun frameAt(timeUs: Long, maxWidthPx: Int): Bitmap {
                calls++
                if (calls == slots) bumpGeneration(view)
                return shared
            }
            override fun close() {}
        }

        view.loadThumbs(frames, 300, 60, gen)
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals("a load overtaken on its last frame installed thumbnails", 0,
            view.loadedSlots())
        assertTrue("the overtaken load did not recycle what it decoded", shared.isRecycled)
    }
}
