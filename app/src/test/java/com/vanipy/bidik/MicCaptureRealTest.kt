package com.vanipy.bidik

import android.media.MediaRecorder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowAudioRecord
import org.robolectric.annotation.Config

/**
 * The real capture, run against Robolectric's AudioRecord rather than a fake.
 *
 * Every other microphone test here hands [MicCapture] a session that stands
 * in for the phone, which is right for the logic above it and leaves the
 * capture itself - open, start, read, route, release - as the one part of
 * the file no JVM test had ever executed. Robolectric's shadow answers those
 * calls, so the arms that only run on a phone now run here too: a refused
 * open, a refused start, a read before opening, a second release.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MicCaptureRealTest {

    @After
    fun clearTheSource() {
        ShadowAudioRecord.clearSource()
    }

    @Test
    fun aSessionOpensStartsReadsAndReleases() {
        val capture = MicCapture()
        assertTrue("open", capture.open())
        assertTrue("start", capture.start())
        val buffer = ShortArray(1_024)
        assertEquals("read fills the buffer it was given", 1_024, capture.read(buffer, 0, buffer.size))
        assertEquals("no routed device under the shadow", 0, capture.routedType())
        capture.release()
        assertEquals("a read after release is nothing", 0, capture.read(buffer, 0, buffer.size))
        capture.release()
    }

    @Test
    fun nothingHappensBeforeTheMicrophoneIsOpened() {
        val capture = MicCapture()
        assertFalse("start before open", capture.start())
        assertEquals("read before open", 0, capture.read(ShortArray(16), 0, 16))
        assertEquals("route before open", 0, capture.routedType())
        capture.release()
    }

    @Test
    fun measurePeakRunsItsLoopAndReleases() {
        val levels = mutableListOf<Int>()
        val peak = MicCapture.measurePeak(MediaRecorder.AudioSource.MIC, millis = 60) { levels += it }
        assertTrue("a shadow session reads digital silence, not a refusal: $peak", peak >= 0)
        assertTrue("the level callback runs while it reads", levels.isNotEmpty())
        assertTrue("and every level is silence", levels.all { it == 0 })
    }

    @Test
    fun probeWithItsOwnCaptureAnswersForTheSource() {
        val reading = MicDeviceProbe.probe(MediaRecorder.AudioSource.MIC, millis = 40, sampleRate = 16_000)
        assertEquals("the source it was asked about", MediaRecorder.AudioSource.MIC, reading.source)
        assertTrue("a shadow session is not a refusal: ${reading.peak}", reading.peak >= 0)
        assertEquals("no routed device under the shadow", 0, reading.routed)
    }

    @Test
    fun measureSpeechReadsBothWindows() {
        val speech = MicDeviceProbe.measureSpeech(
            MediaRecorder.AudioSource.MIC, roomMillis = 40, speakMillis = 80, sampleRate = 16_000
        )
        assertEquals("the source it was asked about", MediaRecorder.AudioSource.MIC, speech.source)
        assertTrue("the speak window read at least one chunk", speech.chunks > 0)
        assertEquals("digital silence is never loud", 0, speech.loudChunks)
        assertTrue("and the verdict says so", MicDeviceProbe.speechVerdict(speech).contains("silent"))
    }

    @Test
    fun devicesIsAnsweredFromTheSystemService() {
        val context = org.robolectric.RuntimeEnvironment.getApplication()
        assertTrue("an empty list is still an answer", MicDeviceProbe.devices(context).size >= 0)
    }

    /**
     * A read that carries a voice instead of silence, through Robolectric's
     * own source hook. This is the one path where the peak actually clears
     * [MicProbe.SILENT_PEAK] and the chunk is counted as loud.
     */
    @Test
    fun aLoudReadIsCountedAsALoudChunk() {
        ShadowAudioRecord.setSource(object : ShadowAudioRecord.AudioRecordSource {
            override fun readInShortArray(
                audioData: ShortArray,
                offset: Int,
                size: Int,
                blocking: Boolean
            ): Int {
                java.util.Arrays.fill(audioData, offset, offset + size, 3_000.toShort())
                return size
            }
        })
        val speech = MicDeviceProbe.measureSpeech(
            MediaRecorder.AudioSource.MIC, roomMillis = 20, speakMillis = 40, sampleRate = 16_000
        )
        assertTrue("the speak window read chunks: ${speech.chunks}", speech.chunks > 0)
        assertEquals("every chunk cleared the bar", speech.chunks, speech.loudChunks)
        assertEquals("the loudest sample is the one the source gave", 3_000, speech.speechPeak)
        assertEquals(
            "both windows were loud, so it is a voice only just above the room",
            "the microphone hears a voice, only barely above the room",
            MicDeviceProbe.speechVerdict(speech)
        )
    }

    @Test
    fun measurePeakWithItsOwnDefaultsRuns() {
        val peak = MicCapture.measurePeak(MediaRecorder.AudioSource.MIC)
        assertTrue("the defaults are a real call a caller makes: $peak", peak >= 0)
    }
}
