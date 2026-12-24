package com.vanipy.bidik

import android.graphics.Bitmap
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The seek fallback the trim screen takes when the one-decode pass fails: it
 * samples through the trim screen's FrameSource instead of opening a decoder
 * itself. Robolectric bitmaps stand in for decoded frames, so the fallback is
 * proven here rather than only on a device.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LoopSeekFallbackTest {

    /** A frame whose bright block moves one cell every 200 ms: an 800 ms cycle. */
    private class FakeSource(
        private val width: Int = 8,
        private val height: Int = 6,
    ) : FrameSource {
        var asked = 0
        var closed = false

        override fun durationMs(): Long = 5_000L

        override fun frameAt(timeUs: Long, maxWidthPx: Int): Bitmap? {
            asked++
            val col = ((timeUs / 200_000L) % 4L).toInt()
            val pixels = IntArray(width * height) { 0xFF202020.toInt() }
            for (row in 1 until height - 1) {
                pixels[row * width + col] = 0xFFDCDCDC.toInt()
            }
            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            bitmap.setPixels(pixels, 0, width, 0, 0, width, height)
            return bitmap
        }

        override fun close() {
            closed = true
        }
    }

    @Test
    fun theFallbackSamplesThroughTheFrameSourceAndFindsTheLoop() {
        val source = FakeSource()
        val stages = mutableListOf<String>()
        val analysis = analyzeLoopBySeeking(
            clipMs = 5_000L,
            maskTopFraction = 0f,
            maskBottomFraction = 0f,
            source = source,
            onStage = { stage, _, _ -> stages.add(stage) },
        )
        assertTrue("the source was asked for frames", source.asked > 0)
        assertTrue("stages $stages", stages.contains("matching frames"))
        assertTrue("no loop through the fallback", analysis.result.candidates.isNotEmpty())
        assertFalse(analysis.cancelled)
    }

    @Test
    fun aSourceThatAnswersNothingReturnsAnEmptySearch() {
        val empty = object : FrameSource {
            override fun durationMs(): Long = 5_000L
            override fun frameAt(timeUs: Long, maxWidthPx: Int): Bitmap? = null
            override fun close() {}
        }
        val analysis = analyzeLoopBySeeking(
            clipMs = 5_000L,
            maskTopFraction = 0f,
            maskBottomFraction = 0f,
            source = empty,
        )
        assertTrue(analysis.result.candidates.isEmpty())
    }

    @Test
    fun aCancelledFallbackSaysSo() {
        val analysis = analyzeLoopBySeeking(
            clipMs = 5_000L,
            maskTopFraction = 0f,
            maskBottomFraction = 0f,
            source = FakeSource(),
            shouldStop = { true },
        )
        assertTrue(analysis.cancelled)
    }
}
