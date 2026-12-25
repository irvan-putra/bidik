package com.vanipy.bidik

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The two arms of setSpan the existing tests never asked for: ends handed
 *  over the wrong way round, and a span shorter than the minimum. */
class TrimSelectionSpanTest {

    @Test
    fun endsGivenTheWrongWayRoundAreOrdered() {
        val s = TrimSelection(10_000L)
        s.setSpan(6_000L, 2_000L)
        assertEquals(2_000L, s.startMs)
        assertEquals(6_000L, s.endMs)
    }

    @Test
    fun aSpanShorterThanTheMinimumGrowsAroundItsCentre() {
        val s = TrimSelection(10_000L)
        s.setSpan(5_000L, 5_000L)
        assertTrue("the span is at least the minimum", s.endMs - s.startMs >= s.minSpanMs())
        assertEquals("and it stays around the point it was given", 5_000L, (s.startMs + s.endMs) / 2)
    }

    @Test
    fun aMinimumSpanAtTheVeryEndIsPulledInsideTheClip() {
        val s = TrimSelection(10_000L)
        s.setSpan(10_000L, 10_000L)
        assertEquals(10_000L, s.endMs)
        assertEquals(10_000L - s.minSpanMs(), s.startMs)
    }
}
