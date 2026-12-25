package com.vanipy.bidik

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

/**
 * The recorder's microphone, against a session that answers for itself.
 *
 * <p>The class was listed as device-only because one of its arms - a microphone that opens and
 * then refuses to start - needs a phone that does exactly that, and no emulator does. The session
 * is a constructor parameter now, so the arm is a fake that opens and then refuses, which is what
 * a phone does and what the code has to survive.
 */
class AudioRecordMicTest {
    private class FakeSession(
        private val opens: Boolean = true,
        private val starts: Boolean = true,
        private val samples: Int = 0,
        private val routed: Int = 0,
    ) : MicSession {
        var released = false
        override fun open(): Boolean = opens
        override fun start(): Boolean = starts
        override fun read(buffer: ShortArray, offset: Int, count: Int): Int = samples
        override fun routedType(): Int = routed
        override fun release() {
            released = true
        }
    }

    private fun mic(session: MicSession) = AudioRecordMic(48_000, 1, 1, session)

    @Test
    fun `a microphone that will not open is refused before anything starts`() {
        val error = assertThrows(IllegalStateException::class.java) {
            mic(FakeSession(opens = false)).start()
        }
        assertEquals("the microphone was refused", error.message)
    }

    @Test
    fun `a microphone that opens and then refuses to start is refused`() {
        val error = assertThrows(IllegalStateException::class.java) {
            mic(FakeSession(opens = true, starts = false)).start()
        }
        assertEquals("the microphone was refused", error.message)
    }

    @Test
    fun `a microphone that opens and starts is left alone`() {
        mic(FakeSession()).start()
    }

    @Test
    fun `reads, the routed type and the release are the session's own`() {
        val session = FakeSession(samples = 960, routed = 7)
        val mic = mic(session)

        assertEquals("the read count is the session's", 960, mic.read(ShortArray(960), 0, 960))
        assertEquals("the routed type is the session's", 7, mic.routedType())

        mic.release()

        assertEquals("the release reaches the session", true, session.released)
    }
}
