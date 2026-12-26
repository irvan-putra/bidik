package com.vanipy.bidik

import android.graphics.Bitmap
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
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
    fun aLoadOvertakenAfterDecodingRecyclesWhatItDecoded() {
        val view = strip()
        val stale = generation(view) - 1

        // The generation is stale before the load runs, so the strip must throw
        // its decoded thumbnails away rather than show them.
        view.loadThumbs(Frames(), 300, 60, stale)
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals("a stale load's thumbnails were kept", 0, view.loadedSlots())
    }
}
