package com.vanipy.bidik

import android.media.MediaRecorder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The production path through the probe, with no fake in the way.
 *
 * [MicDeviceProbeProbeTest] drives the loop with a session that answers; this one calls
 * [MicDeviceProbe.probe] the way [DubActivity] does, so the default session - the one line
 * that builds a real [MicCapture] - is exercised too. On the JVM there is no microphone, so
 * what is proven here is that the real session is refused cleanly instead of crashing: the
 * probe reports the source it asked for with no signal, which is what the app's export reads
 * as "this source refused to open".
 */
@RunWith(RobolectricTestRunner::class)
class MicDeviceProbeRealSessionTest {

    @Test
    fun theRealSessionReportsTheSourceItAskedForInsteadOfThrowing() {
        val source = MediaRecorder.AudioSource.MIC
        val reading = MicDeviceProbe.probe(source, millis = 1, sampleRate = 8_000)
        assertEquals(source, reading.source)
        assertTrue(
            "a source with no recorder behind it reads as no signal, got peak ${reading.peak}",
            reading.peak <= 0
        )
    }

    @Test
    fun everySourceInTheListAnswersThroughTheRealSession() {
        val readings = MicDeviceProbe.SOURCES.map {
            MicDeviceProbe.probe(it, millis = 1, sampleRate = 8_000)
        }
        assertEquals(MicDeviceProbe.SOURCES.size, readings.size)
        assertEquals(MicDeviceProbe.SOURCES, readings.map { it.source })
        println("real-session peaks: " + readings.joinToString { "${MicDeviceProbe.sourceName(it.source)}=${it.peak}/${it.routed}" })
    }
}
