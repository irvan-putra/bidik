package com.vanipy.bidik

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File

/**
 * The recorder's edges: prepared twice, started before it was prepared,
 * stopped before it started, and a microphone that refuses to let go.
 *
 * None of this is the recording itself - that is DubRecorderLevelTest's job.
 * These are the answers the recorder gives when it is used out of order or the
 * phone misbehaves: a sentence the screen shows, or a crash it does not have.
 */
class DubRecorderContractTest {

    /** A microphone with no signal, that counts what is asked of it. */
    private class FakeMic : DubRecorder.Mic {
        var starts = 0
            private set
        var released = 0
            private set
        var throwOnRelease = false

        override fun start() {
            starts++
        }

        override fun read(buffer: ShortArray, offset: Int, count: Int): Int {
            Thread.sleep(2)
            return 0
        }

        override fun release() {
            released++
            if (throwOnRelease) throw IllegalStateException("the microphone is already gone")
        }
    }

    private fun spool(): DubSpool =
        DubSpool(DubSpool.newFile(File(System.getProperty("java.io.tmpdir"))))

    private fun recorder(
        mic: DubRecorder.Mic?,
        open: ((Int) -> DubRecorder.Mic)? = null
    ) = DubRecorder(
        spool = spool(),
        isPlaying = { false },
        playerPositionMs = { 0L },
        limitMs = { 0L },
        mic = mic,
        openMic = open
    )

    @Test
    fun preparingTwiceDoesNotOpenASecondMicrophone() {
        val mic = FakeMic()
        val r = recorder(mic)
        r.prepare()
        r.prepare()
        r.start()
        r.stop()
        assertEquals("the source already open is the one that starts", 1, mic.starts)
        assertEquals("and it is let go of once", 1, mic.released)
    }

    @Test
    fun startingBeforePreparingSaysWhichCallWasMissed() {
        val r = recorder(mic = null, open = null)
        try {
            r.start()
            fail("starting with nothing prepared must not silently record nothing")
        } catch (e: IllegalStateException) {
            assertEquals("prepare() first", e.message)
        }
    }

    @Test
    fun stoppingBeforeStartingIsHarmless() {
        assertEquals("nothing was written", 0L, recorder(FakeMic()).stop())
    }

    @Test
    fun aMicrophoneThatRefusesToLetGoIsStillStopped() {
        val mic = FakeMic().apply { throwOnRelease = true }
        val r = recorder(mic)
        r.prepare()
        r.start()
        // The take ends either way: a phone whose microphone will not close
        // must not leave the screen believing a recording is still running.
        r.stop()
        assertEquals("release was still asked for", 1, mic.released)
    }

    @Test
    fun prepareOpensTheSourceItWasGiven() {
        val mic = FakeMic()
        val r = recorder(mic = null, open = { mic })
        r.prepare()
        r.start()
        r.stop()
        assertTrue("the supplied microphone is the one that ran", mic.starts == 1)
        assertTrue("and the one that was released", mic.released == 1)
    }
}
