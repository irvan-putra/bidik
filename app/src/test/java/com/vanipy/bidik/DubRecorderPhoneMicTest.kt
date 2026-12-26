package com.vanipy.bidik

import android.media.MediaRecorder
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

/**
 * A take with no microphone handed to it opens the phone's own.
 *
 * The recorder takes a stand-in microphone or an opener so tests can run without
 * one; with neither, it falls back to the phone's own source. That fallback is
 * what a real take uses on every phone, so it is the line that matters most and
 * the one a JVM reaches last.
 */
class DubRecorderPhoneMicTest {

    private fun spool(): DubSpool =
        DubSpool(DubSpool.newFile(File(System.getProperty("java.io.tmpdir"))))

    @Test
    fun aTakeThatNeverRanHasCountedNothing() {
        val take = DubRecorder(
            spool = spool(),
            isPlaying = { false },
            playerPositionMs = { 0L },
            limitMs = { 0L },
            mic = null,
            openMic = null,
            source = MediaRecorder.AudioSource.MIC
        )

        assertEquals("a take that never ran counted loud chunks", 0, take.loudChunks)
        assertEquals("a take that never ran counted resyncs", 0, take.resyncs)
    }

    @Test
    fun withNoMicrophoneHandedInTheTakeOpensThePhonesOwn() {
        val take = DubRecorder(
            spool = spool(),
            isPlaying = { false },
            playerPositionMs = { 0L },
            limitMs = { 0L },
            mic = null,
            openMic = null,
            source = MediaRecorder.AudioSource.MIC
        )

        // Robolectric's AudioRecord accepts being opened, so the fallback builds
        // the phone's own source rather than refusing; if a device's refuses,
        // prepare() throws and that is the caller's catch, not this line.
        take.prepare()

        // What the fallback built, not the local val: a take that prepared has a
        // microphone in hand, and it is the phone's own source.
        val record = DubRecorder::class.java.getDeclaredField("record")
        record.isAccessible = true
        assertNotNull("the take opened no microphone at all", record.get(take))
        assertEquals("the take opened a source it was not asked for",
            MediaRecorder.AudioSource.MIC, take.currentSource)
        take.stop()
    }
}
