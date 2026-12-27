package com.vanipy.bidik

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * One microphone, one capture.
 *
 * The dub kept its own AudioRecord next to the camera screen's, and on his
 * phone the two copies of the same construction disagreed by 40 dB. That is
 * not a difference anyone can reason about from the outside, so the app now
 * opens a microphone in exactly one file, and this fails the build if a
 * second one appears.
 */
class SingleCaptureTest {

    private fun sources(): List<File> {
        val dirs = listOf(
            File("src/main/java/com/vanipy/bidik"),
            File("app/src/main/java/com/vanipy/bidik")
        )
        val dir = dirs.firstOrNull { it.isDirectory } ?: error("no sources found")
        return dir.walkTopDown().filter { it.isFile && it.extension == "kt" }.toList()
    }

    /**
     * Files allowed to construct an AudioRecord, with the reason. The screen
     * recorder mixes the phone's playback with the microphone in one loop,
     * so it reads two records of different shapes at once and cannot hand
     * that to a single-source capture. The dub and the camera probe can, and
     * do.
     *
     * RealRecord.kt is on this list because it is the one file that owns the
     * platform call: it was split out of MicCapture.kt so the session logic
     * beside it stays provable on a JVM, and the construction went with it.
     * That is the rule being extended for a file that owns the call, not the
     * rule being relaxed - a fourth file that opens a microphone still fails
     * this test, and the two that do it now both go through MicCapture.
     */
    private val allowed = mapOf(
        "MicCapture.kt" to "the shared microphone capture",
        "RealRecord.kt" to "the shared capture's device half, split out of MicCapture.kt",
        "AppAudioRecorder.kt" to "screen recorder: playback plus mic in one loop"
    )

    @Test
    fun noThirdCopyOfTheCaptureAppears() {
        val offenders = sources()
            .filter { it.name !in allowed.keys }
            .filter { it.readText().contains("AudioRecord(") }
            .map { it.name }
        assertTrue(
            "a microphone may only be opened in ${allowed.keys}, found a copy in: $offenders",
            offenders.isEmpty()
        )
    }

    @Test
    fun theDubAndTheCameraProbeBothUseTheSharedCapture() {
        val byName = sources().associateBy { it.name }
        // The dub's microphone moved to its own file when the recorder was
        // split from the device half; the invariant is that it still captures
        // through the one shared capture, not which file it sits in.
        val dubMic = byName.getValue("AudioRecordMic.kt").readText()
        val probe = byName.getValue("MicProbe.kt").readText()
        assertTrue("the dub recorder must capture through MicCapture", dubMic.contains("MicCapture("))
        assertTrue("the camera probe must capture through MicCapture", probe.contains("MicCapture."))
    }
}
