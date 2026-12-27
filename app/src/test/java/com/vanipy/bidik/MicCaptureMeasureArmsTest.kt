package com.vanipy.bidik

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The three ways [MicCapture.measurePeak] comes back with nothing, driven
 * through a microphone it is handed rather than one it opens.
 *
 * A JVM's AudioRecord opens and starts every time, so the arms where the phone
 * refuses - the microphone is taken, the source is not there, the read throws -
 * could never run anywhere but on a phone. The capture is a parameter now, the
 * same shape as the loudness measurement takes its decode.
 */
@RunWith(RobolectricTestRunner::class)
class MicCaptureMeasureArmsTest {

    private class Session(
        private val opens: Boolean = true,
        private val starts: Boolean = true,
        private val readThrows: Boolean = false,
        private val readReturns: Int = 0
    ) : MicSession {
        var released = false
            private set

        override fun open(): Boolean = opens

        override fun start(): Boolean = starts

        override fun read(buffer: ShortArray, offset: Int, count: Int): Int {
            if (readThrows) throw IllegalStateException("the microphone went away")
            return readReturns
        }

        override fun routedType(): Int = 0

        override fun release() {
            released = true
        }
    }

    private fun peak(session: Session): Int =
        MicCapture.measurePeak(
            android.media.MediaRecorder.AudioSource.MIC,
            millis = 10,
            captureFactory = { _, _ -> session }
        )

    @Test
    fun aMicrophoneThatWillNotOpenMeasuresNothing() {
        assertEquals("a microphone that would not open reported a level", -1, peak(Session(opens = false)))
    }

    @Test
    fun aMicrophoneThatWillNotStartIsReleasedAndMeasuresNothing() {
        val session = Session(starts = false)

        assertEquals("a microphone that would not start reported a level", -1, peak(session))
        assertTrue("the microphone was not let go when it would not start", session.released)
    }

    @Test
    fun aReadThatThrowsMeasuresNothingAndStillLetsGo() {
        val session = Session(readThrows = true)

        assertEquals("a read that threw reported a level", -1, peak(session))
        assertTrue("the microphone was not let go after a failed read", session.released)
    }

    @Test
    fun aReadThatReturnsNothingLeavesTheLevelAtZero() {
        val session = Session(readReturns = 0)

        assertEquals("a silent read reported a level", 0, peak(session))
        assertTrue("the microphone was not let go", session.released)
    }
}
