package com.vanipy.bidik

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The tape arithmetic and the stored script. The screen owns the camera;
 * this is the part that can be checked on a machine.
 */
@RunWith(RobolectricTestRunner::class)
class TeleprompterScriptTest {

    private val context: Application = ApplicationProvider.getApplicationContext()

    @Test
    fun aScriptThatFitsTheScreenDoesNotMove() {
        assertEquals(0, TeleprompterScript.scrollOffsetPx(800, 1200, 10_000L))
        assertEquals(0, TeleprompterScript.scrollOffsetPx(1200, 1200, 19_000L))
    }

    @Test
    fun theTextHoldsStillFirstThenMoves() {
        // 2400px of text in a 1200px window: 1200px of travel.
        assertEquals(0, TeleprompterScript.scrollOffsetPx(2400, 1200, 0L))
        assertEquals(0, TeleprompterScript.scrollOffsetPx(2400, 1200, TeleprompterScript.HOLD_MS))
        val halfway = TeleprompterScript.scrollOffsetPx(2400, 1200, 10_000L)
        assertTrue("halfway should be partway down, was $halfway", halfway in 400..800)
    }

    @Test
    fun theEndOfTheScriptIsReachedByTheEndOfTheClip() {
        // The whole script has to be readable inside the 20 seconds: the
        // last pixel of travel lands at or before the stop.
        assertEquals(1200, TeleprompterScript.scrollOffsetPx(2400, 1200, TeleprompterScript.CLIP_MS))
        assertEquals(1200, TeleprompterScript.scrollOffsetPx(2400, 1200, 99_000L))
    }

    @Test
    fun theTapeOnlyEverMovesDown() {
        var previous = -1
        var t = 0L
        while (t <= TeleprompterScript.CLIP_MS) {
            val offset = TeleprompterScript.scrollOffsetPx(3000, 1000, t)
            assertTrue("scrolled backwards at ${t}ms", offset >= previous)
            previous = offset
            t += 250L
        }
    }

    @Test
    fun theCountdownCountsDownAndThenStarts() {
        assertEquals("3", TeleprompterScript.countdownLabel(1))
        assertEquals("2", TeleprompterScript.countdownLabel(2))
        assertEquals("1", TeleprompterScript.countdownLabel(3))
        assertNull(TeleprompterScript.countdownLabel(4))
        assertNull(TeleprompterScript.countdownLabel(0))
    }

    @Test
    fun secondsLeftCountsUpwardsToTheHardStop() {
        assertEquals(20, TeleprompterScript.secondsLeft(0L))
        // Rounded up: a millisecond in, the full 20 seconds are still
        // ahead, and the last second shows as 1 rather than 0.
        assertEquals(20, TeleprompterScript.secondsLeft(1L))
        assertEquals(19, TeleprompterScript.secondsLeft(1_000L))
        assertEquals(1, TeleprompterScript.secondsLeft(19_500L))
        assertEquals(0, TeleprompterScript.secondsLeft(20_000L))
        assertEquals(0, TeleprompterScript.secondsLeft(25_000L))
    }

    @Test
    fun theScriptIsKeptOnThePhoneForTheNextTime() {
        TeleprompterScript.set(context, "Merry Christmas from the Jakarta Build Club.")
        assertEquals(
            "Merry Christmas from the Jakarta Build Club.",
            TeleprompterScript.get(context)
        )
        TeleprompterScript.set(context, "")
        assertEquals("", TeleprompterScript.get(context))
    }

    @Test
    fun theSpokenCheckRemembersWhichSourceRatedBest() {
        // The take prefers the source that measured well while he spoke;
        // both halves of that reading have to survive the round trip.
        TeleprompterScript.setSpokenCheck(context, source = 1, peak = 8421)
        assertEquals(1, TeleprompterScript.spokenSource(context))
        assertEquals(8421, TeleprompterScript.spokenPeak(context))

        TeleprompterScript.setSpokenCheck(context, source = 0, peak = 300)
        assertEquals(0, TeleprompterScript.spokenSource(context))
        assertEquals(300, TeleprompterScript.spokenPeak(context))
    }

    @Test
    fun anUnratedMicrophoneReadsAsTheFirstSourceAtZero() {
        // Nothing stored yet: the first source, no reading. A missing
        // preference must never read as a rating nobody took.
        assertEquals(0, TeleprompterScript.spokenSource(context))
        assertEquals(0, TeleprompterScript.spokenPeak(context))
    }

    @Test
    fun theTextSizeIsKeptBetweenSessions() {
        assertEquals(26f, TeleprompterScript.textSize(context), 0.01f)
        TeleprompterScript.setTextSize(context, 34.5f)
        assertEquals(34.5f, TeleprompterScript.textSize(context), 0.01f)
    }

    @Test
    fun theScrollIsPacedToTheVideoItIsReadOver() {
        // 1,000 px of travel on a 14 s video: the text reaches its end as
        // the picture does, instead of running at the 20 s camera pace.
        val content = 1_500
        val viewport = 500
        assertEquals(0, TeleprompterScript.scrollOffsetPxFor(content, viewport, 0, 14_000))
        assertEquals(0, TeleprompterScript.scrollOffsetPxFor(content, viewport, 800, 14_000))
        assertEquals(
            1_000,
            TeleprompterScript.scrollOffsetPxFor(content, viewport, 14_000, 14_000)
        )
        val half = TeleprompterScript.scrollOffsetPxFor(content, viewport, 7_600, 14_000)
        assertTrue("about halfway at halfway: $half", half in 470..530)
    }

    @Test
    fun aScriptThatFitsDoesNotMoveAndAnUnknownLengthDoesNotCrash() {
        assertEquals(0, TeleprompterScript.scrollOffsetPxFor(400, 500, 5_000, 14_000))
        assertEquals(0, TeleprompterScript.scrollOffsetPxFor(1_500, 500, 5_000, 0))
    }
}
