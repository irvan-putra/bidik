package com.vanipy.bidik

import android.media.AudioDeviceInfo
import android.media.AudioRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The microphone's failure paths, which a JVM cannot reach through AudioRecord:
 * a source the phone refuses, a recorder that never initialises, a start that
 * fails because something else holds the device, and a session that dies before
 * it is released.
 *
 * The handle is the seam. It is not a type invented for the test - it is the
 * four calls this class makes on an AudioRecord, and the real implementation is
 * the only one the app builds.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MicCaptureArmsTest {

    private class FakeHandle(
        override val state: Int = AudioRecord.STATE_INITIALIZED,
        private val startThrows: Boolean = false,
        private val routedThrows: Boolean = false,
        private val stopThrows: Boolean = false,
        private val releaseThrows: Boolean = false
    ) : RecordHandle {
        var released = false
        var started = false

        override fun start() {
            if (startThrows) throw IllegalStateException("the device is busy")
            started = true
        }

        override fun read(buffer: ShortArray, offset: Int, count: Int): Int = 0

        override fun routedType(): Int {
            if (routedThrows) throw IllegalStateException("the session is gone")
            return AudioDeviceInfo.TYPE_BUILTIN_MIC
        }

        override fun stop() {
            if (stopThrows) throw IllegalStateException("already stopped")
        }

        override fun release() {
            released = true
            if (releaseThrows) throw IllegalStateException("already released")
        }
    }

    private fun capture(handle: RecordHandle): MicCapture =
        MicCapture().apply { openRecord = { _, _, _ -> handle } }

    @Test
    fun aRecorderThePhoneWillNotInitialiseIsReleasedAndReported() {
        val handle = FakeHandle(state = AudioRecord.STATE_UNINITIALIZED)
        val capture = capture(handle)

        assertFalse("an uninitialised recorder was reported as open", capture.open())
        assertTrue("the recorder that never initialised was left open", handle.released)
    }

    @Test
    fun anOpenThatThrowsIsReportedRatherThanCrashingTheProbe() {
        val capture = MicCapture().apply {
            openRecord = { _, _, _ -> throw IllegalStateException("the source is refused") }
        }
        assertFalse("a refused source was reported as open", capture.open())
    }

    @Test
    fun aRecorderThatRefusesToStartIsReported() {
        val capture = capture(FakeHandle(startThrows = true))
        assertTrue(capture.open())
        assertFalse("a recorder that refused to start was reported as running", capture.start())
    }

    @Test
    fun aRoutingThatCannotBeReadIsZeroRatherThanACrash() {
        val capture = capture(FakeHandle(routedThrows = true))
        assertTrue(capture.open())
        assertEquals("a dead session must not claim a device", 0, capture.routedType())
    }

    @Test
    fun aSessionThatDiesBeforeItIsReleasedIsStillReleased() {
        val handle = FakeHandle(stopThrows = true, releaseThrows = true)
        val capture = capture(handle)
        assertTrue(capture.open())

        // Neither call may escape: this runs in a finally, and a throw here would
        // replace the peak the probe measured with an exception.
        capture.release()
        assertTrue("the handle was not asked to release", handle.released)
        assertEquals("a released session still reports a device", 0, capture.routedType())
    }

    @Test
    fun aReadWithNoOpenRecorderIsZero() {
        assertEquals(0, MicCapture().read(ShortArray(8), 0, 8))
    }
}
