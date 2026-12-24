package com.vanipy.bidik

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The probe loop, driven by a session that answers instead of opening a microphone. Every
 * arm here is a state the phone actually reports: a source that will not open, one that
 * opens but will not start, one that answers samples, one that throws mid-read. The real
 * MicCapture is proven on the emulator; this is the decision making around it.
 */
class MicDeviceProbeProbeTest {

    private class Fake(
        private val opens: Boolean = true,
        private val starts: Boolean = true,
        private val samples: ShortArray? = null,
        private val throwsOnRead: Boolean = false,
        private val routed: Int = 15,
        private val endless: Boolean = false,
    ) : MicSession {
        var released = 0
        var reads = 0

        override fun open(): Boolean = opens
        override fun start(): Boolean = starts
        override fun read(buffer: ShortArray, offset: Int, count: Int): Int {
            reads++
            if (throwsOnRead) throw IllegalStateException("the source went away")
            if (samples == null) return 0
            val n = minOf(count, samples.size)
            samples.copyInto(buffer, offset, 0, n)
            return n
        }
        override fun routedType(): Int = routed
        override fun release() { released++ }
    }

    @Test
    fun aSourceThatWillNotOpenIsAReadingOfMinusOne() {
        val fake = Fake(opens = false)
        val reading = MicDeviceProbe.probe(MicDeviceProbe.SOURCES[0], sampleRate = 8_000) { fake }
        assertEquals(-1, reading.peak)
        assertEquals(MicDeviceProbe.SOURCES[0], reading.source)
        assertEquals("a session that never opened must not be released", 0, fake.released)
    }

    @Test
    fun aSourceThatOpensButWillNotStartIsReleasedAndReadsMinusOne() {
        val fake = Fake(starts = false)
        val reading = MicDeviceProbe.probe(MicDeviceProbe.SOURCES[0], sampleRate = 8_000) { fake }
        assertEquals(-1, reading.peak)
        assertEquals("the session has to be released when it will not start", 1, fake.released)
        assertEquals(0, fake.reads)
    }

    @Test
    fun theLoudestChunkOfTheReadIsThePeak() {
        // Half-scale samples: the peak the probe reports is what the meter shows.
        val half = ShortArray(400) { (Short.MAX_VALUE / 2).toShort() }
        val fake = Fake(samples = half, routed = 7)
        val reading = MicDeviceProbe.probe(MicDeviceProbe.SOURCES[0], millis = 1, sampleRate = 8_000) { fake }
        assertTrue("no samples were read", fake.reads > 0)
        assertEquals((Short.MAX_VALUE / 2).toInt(), reading.peak)
        assertEquals("the routed device is part of the reading", 7, reading.routed)
        assertEquals("the session is released after the loop", 1, fake.released)
    }

    @Test
    fun aReadThatThrowsIsAReadingOfMinusOneAndStillReleases() {
        val fake = Fake(throwsOnRead = true)
        val reading = MicDeviceProbe.probe(MicDeviceProbe.SOURCES[0], millis = 1, sampleRate = 8_000) { fake }
        assertEquals(-1, reading.peak)
        assertEquals("a source that throws mid-read is still released", 1, fake.released)
    }

    @Test
    fun aSourceThatAnswersNothingKeepsTheSilentPeak() {
        val fake = Fake(samples = null)
        val reading = MicDeviceProbe.probe(MicDeviceProbe.SOURCES[0], millis = 1, sampleRate = 8_000) { fake }
        assertEquals(0, reading.peak)
        assertEquals(1, fake.released)
    }

    @Test
    fun withNoReadingsAtAllTheVerdictSaysNoSourceCouldBeOpened() {
        // The empty case is a state the export really reaches on a phone that
        // refuses every source, and it was covered only when some other test
        // happened to reach it: MicDeviceProbe's verdict line swung between two
        // whole-suite runs on identical code.
        assertEquals(
            "no microphone source could be opened",
            MicDeviceProbe.verdict(emptyList())
        )
    }
}
