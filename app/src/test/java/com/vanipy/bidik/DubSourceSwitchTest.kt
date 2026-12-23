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
        override fun start() {
            started = true
        }

        override fun read(buffer: ShortArray, offset: Int, count: Int): Int {
            if (released) return 0
            for (i in 0 until count) buffer[offset + i] = amplitude.toShort()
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
            chooseSwitch = { MediaRecorder.AudioSource.CAMCORDER }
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
            chooseSwitch = { from -> MicProbe.switchTarget(from, 20) }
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
            chooseSwitch = { null }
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
}
