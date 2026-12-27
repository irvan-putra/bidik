package com.vanipy.bidik

import android.media.AudioRecord
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * A phone that refuses a buffer size, a handle that will not initialise, and one
 * whose release also fails on the way out.
 *
 * Opening a microphone is the one thing a JVM test cannot do, so the screen's
 * capture takes its handle from a seam and every arm of the open is meant to be
 * proven. The arm where the handle comes back uninitialised and then refuses to
 * be released was the last one: a dead session that also throws on the way out
 * is exactly the state a phone reaches when the audio server has gone, and the
 * catch around that release had never run.
 */
@RunWith(RobolectricTestRunner::class)
class MicCaptureOpenArmsTest {

    private class Handle(
        override val state: Int,
        private val releaseThrows: Boolean
    ) : RecordHandle {
        var released = false
        override fun start() = Unit
        override fun read(buffer: ShortArray, offset: Int, count: Int): Int = 0
        override fun routedType(): Int = 0
        override fun stop() = Unit
        override fun release() {
            released = true
            if (releaseThrows) throw IllegalStateException("the audio server is gone")
        }
    }

    @Test
    fun aPhoneThatRefusesABufferSizeNeverOpensOne() {
        val capture = MicCapture()
        var asked = false
        capture.minBufferBytes = { 0 }
        capture.openRecord = { _, _, _ ->
            asked = true
            Handle(AudioRecord.STATE_INITIALIZED, releaseThrows = false)
        }

        assertFalse("a refused buffer size must not open the microphone", capture.open())
        assertFalse("a refused buffer size must not even try to open one", asked)
    }

    @Test
    fun aHandleThatNeverInitialisedIsRefused() {
        val handle = Handle(AudioRecord.STATE_UNINITIALIZED, releaseThrows = false)
        val capture = MicCapture()
        capture.openRecord = { _, _, _ -> handle }

        assertFalse("an uninitialised handle must not open the microphone", capture.open())
        assertTrue("the handle must be released on the way out", handle.released)
    }

    @Test
    fun aHandleWhoseReleaseFailsIsStillRefusedQuietly() {
        val handle = Handle(AudioRecord.STATE_UNINITIALIZED, releaseThrows = true)
        val capture = MicCapture()
        capture.openRecord = { _, _, _ -> handle }

        assertFalse("a failed release must not turn into an open microphone", capture.open())
    }

    private fun assertTrue(message: String, value: Boolean) =
        org.junit.Assert.assertTrue(message, value)
}
