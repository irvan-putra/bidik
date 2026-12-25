package com.vanipy.bidik

import android.Manifest
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The recorder's real microphone, on a phone.
 *
 * [AudioRecordMic] is the one part of the recorder a JVM cannot measure: it
 * opens a real [MicCapture], and its two `check` calls are what a refused
 * microphone hits. This opens a session through it the way the dub screen
 * does - prepare, start, read a few chunks, stop - so the device-only list has
 * a test behind it rather than a claim.
 *
 * The emulator's microphone carries room tone or silence, so nothing here
 * asserts on audio content: only that the session opened, started, read
 * without throwing and released.
 */
@RunWith(AndroidJUnit4::class)
class DubRecorderMicTest {

    private fun granted() {
        InstrumentationRegistry.getInstrumentation().uiAutomation
            .grantRuntimePermission(
                InstrumentationRegistry.getInstrumentation().targetContext.packageName,
                Manifest.permission.RECORD_AUDIO
            )
    }

    @Test
    fun aRealSessionOpensStartsReadsAndReleases() {
        granted()
        val dir = InstrumentationRegistry.getInstrumentation().targetContext.cacheDir
        val file = DubSpool.newFile(dir)
        val spool = DubSpool(file)

        val recorder = DubRecorder(
            spool,
            isPlaying = { true },
            playerPositionMs = { 0L },
            limitMs = { 60_000L },
            // No mic seam and no openMic seam: this is the phone's own
            // microphone, through AudioRecordMic.
            source = android.media.MediaRecorder.AudioSource.MIC
        )
        recorder.prepare()
        recorder.start()

        val deadline = System.currentTimeMillis() + 10_000
        while (recorder.chunks == 0 && System.currentTimeMillis() < deadline) {
            Thread.sleep(50)
        }
        recorder.stop()
        recorder.releaseQuietly()

        assertTrue("the real microphone must deliver at least one chunk", recorder.chunks > 0)
        assertTrue("and the take must have written something", recorder.framesWritten > 0L)
        assertTrue("the spool must still hold the take", file.exists())
    }
}
