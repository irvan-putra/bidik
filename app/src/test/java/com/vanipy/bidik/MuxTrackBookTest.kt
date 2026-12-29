package com.vanipy.bidik

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * When the muxer starts, proved without a device.
 *
 * The three orderings here are the ones a recording actually meets: a take with no sound, a take
 * that waits for sound, and a take whose sound failed after the video track was already registered.
 * Getting the last one wrong is what leaves a clip that never stops waiting, or a muxer started
 * twice, and neither shows up on a host that cannot record.
 */
class MuxTrackBookTest {

    private fun started(book: MuxTrackBook) {
        book.markStarted()
    }

    @Test
    fun aTakeWithNoSoundStartsOnItsFirstTrackAndOnlyOnce() {
        val book = MuxTrackBook()

        assertTrue("the video track did not start the muxer", book.trackAdded())
        started(book)
        assertFalse("a second track tried to start the muxer again", book.trackAdded())
    }

    @Test
    fun aTakeThatWaitsForSoundStartsOnTheSecondTrack() {
        val book = MuxTrackBook()
        book.expectAudio(attached = true)

        assertFalse("the video track started a muxer still waiting for sound", book.trackAdded())
        assertTrue("the audio track did not start the muxer", book.trackAdded())
        started(book)
        assertFalse("a third track tried to start the muxer again", book.trackAdded())
    }

    @Test
    fun detachingSoundLeavesTheMuxerWaitingOnlyForVideo() {
        val book = MuxTrackBook()
        book.expectAudio(attached = true)
        book.expectAudio(attached = false)

        assertTrue("the video track did not start a muxer whose sound was detached", book.trackAdded())
    }

    @Test
    fun droppingSoundBeforeAnyTrackLeavesTheVideoTrackToStartIt() {
        val book = MuxTrackBook()
        book.expectAudio(attached = true)

        assertFalse("the muxer started with no track registered", book.audioDropped())
        assertTrue("the video track did not start the muxer after sound was dropped", book.trackAdded())
    }

    @Test
    fun droppingSoundAfterTheVideoTrackStartsTheMuxerWithWhatItHas() {
        val book = MuxTrackBook()
        book.expectAudio(attached = true)
        book.trackAdded()

        assertTrue("sound was dropped and the muxer still waited", book.audioDropped())
        started(book)
        assertFalse("dropping sound again started the muxer twice", book.audioDropped())
    }

    @Test
    fun aTakeThatIsOverCountsFromNothingAgain() {
        val book = MuxTrackBook()
        book.expectAudio(attached = true)
        book.trackAdded()
        book.markStarted()

        book.reset()

        assertFalse("the book still says a muxer is running", book.started)
        assertTrue("the next take's first track did not start the muxer", book.trackAdded())
    }
}
