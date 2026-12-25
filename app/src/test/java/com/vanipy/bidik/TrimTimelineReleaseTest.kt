package com.vanipy.bidik

import android.graphics.Bitmap
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Releasing the strip: the one path that runs when the trim screen goes
 * away, and the one that has to hand everything back - the decoder, every
 * thumbnail it decoded, and a second call that must find nothing to do.
 *
 * It is reached here the way the screen reaches it, with a source that
 * counts its own close, and the thumbnails are put in the cache the way
 * the loader puts them there.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TrimTimelineReleaseTest {

    private class CountingSource(private val durationMs: Long = 10_000L) : FrameSource {
        var closes = 0
        override fun durationMs(): Long = durationMs
        override fun frameAt(timeUs: Long, maxWidthPx: Int): Bitmap? = null
        override fun close() {
            closes++
        }
    }

    private fun strip(): TrimTimelineView = TrimTimelineView(RuntimeEnvironment.getApplication())

    @Suppress("UNCHECKED_CAST")
    private fun thumbsOf(view: TrimTimelineView): HashMap<Int, Bitmap> {
        val field = TrimTimelineView::class.java.getDeclaredField("thumbs")
        field.isAccessible = true
        return field.get(view) as HashMap<Int, Bitmap>
    }

    @Test
    fun releaseBeforeAnythingWasSetIsHarmless() {
        val view = strip()
        view.release()
        view.release()
        assertTrue("and no thumbnails to keep", thumbsOf(view).isEmpty())
    }

    @Test
    fun releaseClosesTheSourceAndRecyclesWhatItDecoded() {
        val view = strip()
        val source = CountingSource()
        view.setSource(source)
        val fresh = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888)
        val recycledAlready = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888)
        recycledAlready.recycle()
        thumbsOf(view).apply {
            put(0, fresh)
            put(1, recycledAlready)
        }

        view.release()

        assertEquals("the source is closed once", 1, source.closes)
        assertTrue("a thumbnail still live is recycled", fresh.isRecycled)
        assertTrue("and the cache is emptied", thumbsOf(view).isEmpty())

        view.release()
        assertEquals("a second release finds no source to close", 1, source.closes)
    }

    @Test
    fun aSecondSourceClosesTheFirst() {
        val view = strip()
        val first = CountingSource()
        val second = CountingSource(4_000L)
        view.setSource(first)
        view.setSource(second)
        assertEquals("setting a source hands the old one back", 1, first.closes)
        view.release()
        assertEquals("and release closes the new one", 1, second.closes)
    }
}
