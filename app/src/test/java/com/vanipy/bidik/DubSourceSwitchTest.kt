package com.vanipy.bidik

import android.media.MediaRecorder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * A take must not keep recording from a source that another measurement says
 * is down.
 *
 * His 09:07 take was recorded from MIC while the phone was feeding almost
 * nothing to it, and at 09:07:40 the same probe read mic_peak=21 against
 * camcorder_peak=766. The source had been chosen from a reading taken while
 * the room was quiet, so the take never noticed. Now the take watches its own
 * first second, and when that is silent it moves to the other source and
 * carries on writing into the same spool.
 *
 * These checks fail if the recorder can sit on a silent source for a whole
 * take while the other source is answering.
 */
class DubSourceSwitchTest {

    /** A microphone that always hands over the same amplitude. */
    private class FakeMic(private val amplitude: Int) : DubRecorder.Mic {
        var started = false
        var released = false
        var served = 0
        override fun start() {
            started = true
        }

        override fun read(buffer: ShortArray, offset: Int, count: Int): Int {
            if (released) return 0
            for (i in 0 until count) buffer[offset + i] = amplitude.toShort()
            served += count
            return count
        }

        override fun release() {
            released = true
        }
    }

    private fun spool(): DubSpool =
        // the spool goes to the JVM's temp dir; the fallback is relative to the
        // build, not a fixed /tmp path, so the test does not depend on the
        // machine it runs on
        DubSpool(DubSpool.newFile(File(System.getProperty("java.io.tmpdir") ?: "build/tmp")))

    @Test
    fun aSilentTakeMovesToTheSourceThatAnswers() {
        val silent = FakeMic(30)
        val loud = FakeMic(9_000)
        val recorder = DubRecorder(
            spool(),
            isPlaying = { true },
            playerPositionMs = { 0L },
            limitMs = { 20_000L },
            source = MediaRecorder.AudioSource.MIC,
            mic = silent,
            openMic = { source ->
                if (source == MediaRecorder.AudioSource.CAMCORDER) loud else silent
            },
            chooseSwitch = { _, _ -> MediaRecorder.AudioSource.CAMCORDER }
        )
        recorder.prepare()
        recorder.start()
        val deadline = System.currentTimeMillis() + 5_000
        while (!recorder.switchedSource && System.currentTimeMillis() < deadline) {
            Thread.sleep(10)
        }
        Thread.sleep(200)
        recorder.stop()

        assertTrue(
            "the take must move off a source that is delivering nothing",
            recorder.switchedSource
        )
        assertTrue(
            "the take must be recording from the source that answers, was ${recorder.micPeak}",
            MicProbe.hasSignal(recorder.micPeak)
        )
        assertTrue("the spool must hold the take", recorder.framesWritten > 0)
        assertTrue("the answering source must have been started", loud.started)
    }

    /**
     * His A24 delivers room tone on MIC and his voice on CAMCORDER, so a take
     * starts on CAMCORDER. Room tone is not "nothing": it is above the noise
     * floor, which is how the earlier "start on whatever the meter heard"
     * rule kept choosing the source that could not hear him. A take on
     * CAMCORDER whose MIC reads nothing must stay where it is.
     */
    @Test
    fun aTakeOnTheCamcorderSourceDoesNotMoveToAMicThatReadsNothing() {
        val roomTone = FakeMic(60)
        val nothing = FakeMic(20)
        val recorder = DubRecorder(
            spool(),
            isPlaying = { true },
            playerPositionMs = { 0L },
            limitMs = { 20_000L },
            source = MediaRecorder.AudioSource.CAMCORDER,
            mic = roomTone,
            openMic = { source ->
                if (source == MediaRecorder.AudioSource.MIC) nothing else roomTone
            },
            chooseSwitch = { from, _ -> MicProbe.switchTarget(from, 20) }
        )
        recorder.prepare()
        recorder.start()
        Thread.sleep(700)
        recorder.stop()

        assertEquals(
            "the take must stay on the camcorder source",
            MediaRecorder.AudioSource.CAMCORDER,
            recorder.currentSource
        )
        assertFalse("it must not move to a source that read nothing", recorder.switchedSource)
    }

    @Test
    fun aTakeOnlyMovesToASourceThatAnswered() {
        assertEquals(null, MicProbe.switchTarget(MediaRecorder.AudioSource.CAMCORDER, 20))
        assertEquals(null, MicProbe.switchTarget(MediaRecorder.AudioSource.CAMCORDER, 60))
        assertEquals(
            MediaRecorder.AudioSource.MIC,
            MicProbe.switchTarget(MediaRecorder.AudioSource.CAMCORDER, 9_000)
        )
        assertEquals(
            MediaRecorder.AudioSource.CAMCORDER,
            MicProbe.switchTarget(MediaRecorder.AudioSource.MIC, 9_000)
        )
        assertEquals(
            MediaRecorder.AudioSource.MIC,
            MicProbe.otherSource(MediaRecorder.AudioSource.CAMCORDER)
        )
    }

    @Test
    fun aTakeStaysPutWhenTheOtherSourceIsSilentToo() {
        val silent = FakeMic(30)
        val alsoSilent = FakeMic(20)
        val recorder = DubRecorder(
            spool(),
            isPlaying = { true },
            playerPositionMs = { 0L },
            limitMs = { 20_000L },
            source = MediaRecorder.AudioSource.MIC,
            mic = silent,
            openMic = { source ->
                if (source == MediaRecorder.AudioSource.CAMCORDER) alsoSilent else silent
            },
            // The measurement the activity would make says the other source is
            // down as well, so the take keeps the one it has.
            chooseSwitch = { _, _ -> null }
        )
        recorder.prepare()
        recorder.start()
        Thread.sleep(400)
        recorder.stop()

        assertFalse(
            "a take must not switch to a source that measured nothing",
            recorder.switchedSource
        )
        assertFalse(
            "a silent take is silent, and the warning is what tells him",
            MicProbe.hasSignal(recorder.micPeak)
        )
    }

    /**
     * A take whose replacement source will not open fails instead of hanging on
     * a microphone that is not there.
     *
     * This is the arm the loop kept dark: after a failed reopen, record is null,
     * and every read returns 0 until the half-second deadline ends the take with
     * failed = true. Nothing reached it before, because no test made a source
     * refuse to come back - the seam did not exist until openMic did.
     */
    @Test
    fun aSourceThatWillNotReopenFailsTheTakeInsteadOfHanging() {
        val silent = FakeMic(30)
        val recorder = DubRecorder(
            spool(),
            isPlaying = { true },
            playerPositionMs = { 0L },
            limitMs = { 20_000L },
            source = MediaRecorder.AudioSource.MIC,
            mic = silent,
            // Every reopen throws: the take loses its microphone for good.
            openMic = { throw IllegalStateException("the source went away") },
            chooseSwitch = { _, _ -> MediaRecorder.AudioSource.CAMCORDER }
        )
        recorder.prepare()
        recorder.start()
        val deadline = System.currentTimeMillis() + 10_000
        while (!recorder.hasFailed && System.currentTimeMillis() < deadline) {
            Thread.sleep(20)
        }
        recorder.stop()

        assertTrue("a take with no microphone left must report failure", recorder.hasFailed)
        assertFalse("it must not claim to have moved to a source", recorder.switchedSource)
        assertTrue("what it did record before the failure must be kept",
            recorder.framesWritten > 0)
    }

    /**
     * A switch whose measurement throws leaves the take on the source it has.
     *
     * The activity's measurement opens the microphone to read the other source,
     * and that can fail. The take must keep writing rather than end because the
     * question could not be answered.
     */
    @Test
    fun aSwitchThatThrowsLeavesTheTakeOnTheSourceItHas() {
        // One counter for every microphone the take opens, so the player's clock
        // keeps moving across the reopen as well.
        val served = java.util.concurrent.atomic.AtomicInteger()
        fun mic(amplitude: Int) = object : DubRecorder.Mic {
            private var released = false
            override fun start() = Unit
            override fun read(buffer: ShortArray, offset: Int, count: Int): Int {
                if (released) return 0
                for (i in 0 until count) buffer[offset + i] = amplitude.toShort()
                served.addAndGet(count)
                return count
            }
            override fun release() { released = true }
        }
        val recorder = DubRecorder(
            spool(),
            isPlaying = { true },
            playerPositionMs = { DubTimeline.msForFrames(served.get().toLong()) },
            limitMs = { 20_000L },
            source = MediaRecorder.AudioSource.MIC,
            mic = mic(30),
            openMic = { mic(30) },
            // The player's clock follows what the microphone has handed over, so
            // the take is never waiting on a player that is not moving - the
            // stall that made the earlier version of this test read six chunks
            // and stop.
            chooseSwitch = { _, _ -> throw IllegalStateException("the measurement failed") }
        )
        recorder.prepare()
        recorder.start()
        val deadline = System.currentTimeMillis() + 10_000
        while (recorder.chunks < 20 && System.currentTimeMillis() < deadline) {
            Thread.sleep(10)
        }
        recorder.stop()

        assertTrue("the take must keep reading past the switch point, read ${recorder.chunks}",
            recorder.chunks >= 20)
        assertFalse("it must not claim to have switched", recorder.switchedSource)
        assertEquals("it must stay on the source it had",
            MediaRecorder.AudioSource.MIC, recorder.currentSource)
        assertTrue("the take must keep writing", recorder.framesWritten > 0)
    }

    /** A microphone factory whose readings share one clock with the player. */
    private class CountingMics(private val amplitude: Int) {
        val served = java.util.concurrent.atomic.AtomicInteger()
        fun open(): DubRecorder.Mic = object : DubRecorder.Mic {
            private var released = false
            override fun start() = Unit
            override fun read(buffer: ShortArray, offset: Int, count: Int): Int {
                if (released) return 0
                for (i in 0 until count) buffer[offset + i] = amplitude.toShort()
                served.addAndGet(count)
                return count
            }
            override fun release() { released = true }
        }
        fun playerMs(): Long = DubTimeline.msForFrames(served.get().toLong())
    }

    @Test
    fun aTakeWithNoMeasurementToAskKeepsTheSourceItHas() {
        val mics = CountingMics(30)
        val recorder = DubRecorder(
            spool(),
            isPlaying = { true },
            playerPositionMs = { mics.playerMs() },
            limitMs = { 20_000L },
            source = MediaRecorder.AudioSource.MIC,
            mic = mics.open(),
            openMic = { mics.open() }
            // chooseSwitch left out on purpose: a take can run with no way to ask
            // which other source answers.
        )
        recorder.prepare()
        recorder.start()
        val deadline = System.currentTimeMillis() + 10_000
        while (recorder.chunks < 20 && System.currentTimeMillis() < deadline) {
            Thread.sleep(10)
        }
        recorder.stop()

        assertTrue("the take must keep reading past the switch point, read ${recorder.chunks}",
            recorder.chunks >= 20)
        assertFalse("it must not claim to have switched", recorder.switchedSource)
        assertEquals("it must stay on the source it had",
            MediaRecorder.AudioSource.MIC, recorder.currentSource)
    }

    @Test
    fun aSwitchTargetThatIsTheCurrentSourceChangesNothing() {
        val mics = CountingMics(30)
        val recorder = DubRecorder(
            spool(),
            isPlaying = { true },
            playerPositionMs = { mics.playerMs() },
            limitMs = { 20_000L },
            source = MediaRecorder.AudioSource.MIC,
            mic = mics.open(),
            openMic = { mics.open() },
            // A measurement that names the source already in use.
            chooseSwitch = { _, _ -> MediaRecorder.AudioSource.MIC }
        )
        recorder.prepare()
        recorder.start()
        val deadline = System.currentTimeMillis() + 10_000
        while (recorder.chunks < 20 && System.currentTimeMillis() < deadline) {
            Thread.sleep(10)
        }
        recorder.stop()

        assertTrue("the take must keep reading past the switch point, read ${recorder.chunks}",
            recorder.chunks >= 20)
        assertFalse("naming the current source is not a switch", recorder.switchedSource)
        assertEquals(MediaRecorder.AudioSource.MIC, recorder.currentSource)
    }

    /**
     * A player that dies mid-take ends the take instead of the app.
     *
     * This is the arm the loop's own catch exists for, and until now nothing
     * reached it on purpose: the other tests that fail a take do it through
     * the half-second read deadline, which is a race against the clock. Here
     * the player's clock throws on the first chunk, so the catch runs once,
     * in the same place, every run - and the take still reports that nothing
     * was recorded rather than taking the app down with it.
     */
    @Test
    fun aPlayerThatDiesMidTakeFailsTheTakeInsteadOfTheApp() {
        // start() reads the player's clock once itself, so the failure is armed
        // only after the take is running: from then on the next read throws.
        val playerDead = java.util.concurrent.atomic.AtomicBoolean(false)
        val recorder = DubRecorder(
            spool(),
            isPlaying = { true },
            playerPositionMs = {
                if (playerDead.get()) throw IllegalStateException("the player died") else 0L
            },
            limitMs = { 20_000L },
            source = MediaRecorder.AudioSource.MIC,
            mic = FakeMic(9_000)
        )
        recorder.prepare()
        recorder.start()
        playerDead.set(true)
        val deadline = System.currentTimeMillis() + 10_000
        while (!recorder.hasFailed && System.currentTimeMillis() < deadline) {
            Thread.sleep(10)
        }
        recorder.stop()

        assertTrue("a take whose player died must report failure", recorder.hasFailed)
        assertFalse("and it must not claim to have moved to another source", recorder.switchedSource)
    }
}
