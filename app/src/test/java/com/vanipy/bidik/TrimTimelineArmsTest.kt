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
}
