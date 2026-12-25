package com.vanipy.bidik

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

/**
 * The route a take reports, both ways it can answer.
 *
 * The screen reads the route once, on a take it has just armed, and whether
 * that read finds the phone's own microphone or a stand-in depends on how far
 * the arming got. So the two arms of [DubRecorder.routedType] were covered or
 * missed by luck, and the gate caught the line moving between two runs of one
 * commit: run 51762042102 measured DubRecorder at 1 missed instruction, run
 * 51762777755 at 4, with this line among the ones that moved.
 *
 * Each arm is asked for directly here, so neither depends on the arming path.
 */
class DubRecorderRouteTest {

    /** A microphone that is not the phone's: the recorder has to answer 0. */
    private class NotThePhone : DubRecorder.Mic {
        override fun start() = Unit
        override fun read(buffer: ShortArray, offset: Int, count: Int): Int = 0
        override fun release() = Unit
    }

    private fun spool(): DubSpool =
        DubSpool(DubSpool.newFile(File(System.getProperty("java.io.tmpdir"))))

    private fun recorder(mic: DubRecorder.Mic?) = DubRecorder(
        spool = spool(),
        isPlaying = { false },
        playerPositionMs = { 0L },
        limitMs = { 0L },
        mic = mic
    )

    @Test
    fun nothingPreparedMeansNoRoute() {
        assertEquals(
            "there is no recorder yet, so there is no route to report",
            0,
            recorder(null).routedType()
        )
    }

    @Test
    fun aStandInMicrophoneReportsNoRoute() {
        val take = recorder(NotThePhone())
        take.prepare()
        assertEquals(
            "a stand-in is not the phone, so its route is unknown",
            0,
            take.routedType()
        )
    }

    @Test
    fun thePhonesOwnMicrophoneIsAskedForItsRoute() {
        val take = recorder(null)
        take.prepare()
        assertEquals(
            "a capture that has not been opened has no routed device",
            0,
            take.routedType()
        )
    }
}
