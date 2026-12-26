package com.vanipy.bidik

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import kotlin.math.PI
import kotlin.math.sin

/**
 * A known sound goes in at the recorder's input and is measured at the end
 * of the spool.
 *
 * The build machine has no microphone, so the recorder takes its sound
 * source as an argument and this test supplies a generated tone with a
 * silence gap in the middle. That is what makes the record path
 * measurable here at all, and it is the test that would have caught both
 * of tonight's defects: the byte-misaligned chunks (the level and the
 * shape would not have matched) and a take that arrives quiet.
 *
 * What this covers: the microphone read, the frame cursor, the write into
 * the spool, and the level maths the boost uses. What it cannot cover: the
 * AAC encode and the mux, because the host has no audio codec - those stay
 * a phone check.
 */
@RunWith(RobolectricTestRunner::class)
class DubRecorderLevelTest {

    private val rate = DubTimeline.SAMPLE_RATE

    /** A 440 Hz tone at [amplitude] of full scale, in frames. */
    private fun tone(seconds: Double, amplitude: Double): ShortArray {
        val frames = (seconds * rate).toInt()
        return ShortArray(frames) { i ->
            (sin(2.0 * PI * 440.0 * i / rate) * amplitude * Short.MAX_VALUE).toInt().toShort()
        }
    }

    private fun silence(seconds: Double): ShortArray = ShortArray((seconds * rate).toInt())

    /** A microphone that serves a fixed signal and then nothing. */
    private class FakeMic(private val pcm: ShortArray) : DubRecorder.Mic {
        var served = 0
            private set

        override fun start() = Unit

        override fun read(buffer: ShortArray, offset: Int, count: Int): Int {
            if (served >= pcm.size) {
                Thread.sleep(2)
                return 0
            }
            val n = minOf(count, pcm.size - served)
            pcm.copyInto(buffer, offset, served, served + n)
            served += n
            return n
        }

        override fun release() = Unit
    }

    private fun newSpool(): DubSpool =
        DubSpool(DubSpool.newFile(File(System.getProperty("java.io.tmpdir"))))

    @Test
    fun aKnownToneComesOutOfTheSpoolAtTheSameLevel() {
        val spool = newSpool()
        try {
            val amplitude = 0.5
            val input = tone(1.0, amplitude) + silence(0.5) + tone(1.0, amplitude)
            // Two seconds of tone past the end of the clip: the source never
            // runs dry during the take, so the recorder is stopped by the
            // test rather than by the microphone going quiet.
            val mic = FakeMic(input + tone(2.0, amplitude))
            val recorder = DubRecorder(
                spool = spool,
                isPlaying = { true },
                playerPositionMs = { DubTimeline.msForFrames(mic.served.toLong()) },
                // The clip ends where the signal ends: the recorder trims a
                // chunk at the picture's end, so the last frames can be a
                // few short of the input.
                limitMs = { DubTimeline.msForFrames(input.size.toLong()) },
                mic = mic
            )
            recorder.prepare()
            recorder.start()
            // Waits for the spool to hold the whole signal, not for the writes
            // to pause. A pause is what a loaded machine produces between two
            // writes, and stopping on one is how this test came out short of the
            // input in the coverage job while passing in the unit-check job. The
            // deadline is still the failure path: if the recorder never gets
            // there, the assertion below reports the counts it did reach.
            val expected = input.size - 64L
            val deadline = System.currentTimeMillis() + 15_000
            while (System.currentTimeMillis() < deadline && spool.frames < expected) {
                Thread.sleep(10)
            }
            recorder.stop()
            assertFalse("the recorder must not report a failure", recorder.hasFailed)

            assertTrue(
                "the whole signal must reach the spool: " + spool.frames + " of " + input.size,
                spool.frames >= input.size - 64L
            )
            val out = ShortArray(input.size)
            spool.read(0, out, out.size)
            assertEquals(
                "the peak must survive the write",
                PcmLevels.peak(input), PcmLevels.peak(out), 0.01
            )
            assertEquals(
                "the loudness must survive the write",
                PcmLevels.rms(input), PcmLevels.rms(out), 0.01
            )
            val gapStart = rate
            val gapEnd = gapStart + (0.5 * rate).toInt()
            var loudestInTheGap = 0
            for (i in gapStart until gapEnd) {
                val value = kotlin.math.abs(out[i].toInt())
                if (value > loudestInTheGap) loudestInTheGap = value
            }
            assertEquals("the silence gap must still be silent", 0, loudestInTheGap)
        } finally {
            spool.delete()
        }
    }

    /**
     * The same tone, but starting as bytes rather than shorts.
     *
     * His dub file carries his voice about 40 dB down, which is the size of a
     * conversion bug - one byte of a 16-bit sample kept instead of both, or a
     * stride off by one. The tone test feeds shorts straight in, so it walks
     * past every byte conversion in the chain. This one starts from the bytes
     * a 16-bit microphone stream really is, unpacks them exactly as the spool
     * and the encoder do, and measures what comes back out.
     */
    @Test
    fun aToneThatStartsAsBytesKeepsItsLevelThroughTheSpool() {
        val spool = newSpool()
        try {
            val amplitude = 0.5
            val input = tone(0.5, amplitude)
            // The microphone's bytes: little-endian pairs, exactly what
            // AudioRecord delivers for ENCODING_PCM_16BIT.
            val asBytes = ByteArray(input.size * 2)
            for (i in input.indices) {
                val value = input[i].toInt()
                asBytes[i * 2] = (value and 0xFF).toByte()
                asBytes[i * 2 + 1] = (value shr 8 and 0xFF).toByte()
            }
            // Unpack the way a 16-bit stream is unpacked, then write it.
            val unpacked = ShortArray(input.size) { i ->
                val lo = asBytes[i * 2].toInt() and 0xFF
                val hi = asBytes[i * 2 + 1].toInt()
                ((hi shl 8) or lo).toShort()
            }
            spool.writeAtBytes(0L, unpacked, unpacked.size)
            val out = ShortArray(input.size)
            spool.read(0, out, out.size)
            assertEquals(
                "a tone that starts as bytes must keep its peak",
                PcmLevels.peak(input), PcmLevels.peak(out), 0.01
            )
            assertEquals(
                "and its loudness",
                PcmLevels.rms(input), PcmLevels.rms(out), 0.01
            )
        } finally {
            spool.delete()
        }
    }

    @Test
    fun theDubTakesTheMicrophoneSourceThatAnswers() {
        // His 0.1.33 take: MIC at the noise floor, while the same phone's
        // camera mic measured thousands. The dub path now measures both
        // sources at its own rate and takes the one with signal.
        assertEquals(
            "a live MIC is used as it is",
            android.media.MediaRecorder.AudioSource.MIC,
            MicProbe.chooseSource(micPeak = 2211, camcorderPeak = 26)
        )
        assertEquals(
            "a silent MIC gives way to a live CAMCORDER",
            android.media.MediaRecorder.AudioSource.CAMCORDER,
            MicProbe.chooseSource(micPeak = 26, camcorderPeak = 2211)
        )
        assertEquals(
            "when both are silent, MIC is kept so the take still has a track",
            android.media.MediaRecorder.AudioSource.MIC,
            MicProbe.chooseSource(micPeak = 26, camcorderPeak = 26)
        )
        assertFalse("26 counts is the noise floor, not a signal", MicProbe.hasSignal(26))
        assertTrue("2211 counts is a live microphone", MicProbe.hasSignal(2211))
    }

    @Test
    fun aQuietTakeIsRaisedToJustUnderFullScale() {
        val spool = newSpool()
        try {
            // 10% of full scale: quiet, but inside the boost's +24 dB
            // ceiling, so the target is reachable without clamping.
            val quiet = tone(0.5, 0.1)
            spool.writeAtBytes(0L, quiet, quiet.size)
            val peak = DubMuxer.spoolPeak(spool)
            assertTrue("a 10% tone measures about -20 dBFS", peak in 0.095..0.105)

            val gain = AudioGain.gainFor(peak)
            assertTrue("a quiet take is raised", gain > 1.0)
            val out = ShortArray(quiet.size)
            spool.read(0, out, out.size)
            val clamped = AudioGain.apply(out, out.size, gain)
            assertEquals("the boost must not clip", 0, clamped)
            assertEquals(
                "the peak lands just under full scale",
                AudioGain.linearOf(AudioGain.TARGET_PEAK_DB),
                PcmLevels.peak(out),
                0.01
            )
        } finally {
            spool.delete()
        }
    }
}
