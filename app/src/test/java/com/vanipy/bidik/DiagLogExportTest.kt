package com.vanipy.bidik

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Every detail the app writes must survive the export.
 *
 * 0.1.37 was built to measure the dub's microphone with and without a
 * player, it did measure it, and the export came back with
 * "[details omitted]" on every new line: the log's allowlist had no pattern
 * for them. The measurement existed and nobody could read it.
 *
 * These tests run the strings the producers actually write through the
 * export's filter, so a new log line without a matching pattern fails here
 * instead of failing silently on his phone.
 */
class DiagLogExportTest {

    @Test
    fun theDubCaptureMeasurementsSurviveTheExport() {
        val readings = CaptureDiagnosis.Readings(
            micWithoutPlayer = 2_400,
            camcorderWithoutPlayer = 900,
            micWithPlayer = 20,
            camcorderWithPlayer = 24
        )
        val lines = listOf(
            CaptureDiagnosis.detail(readings),
            CaptureDiagnosis.verdict(readings),
            CaptureDiagnosis.probeDetail(20, 24),
            CaptureDiagnosis.levelsDetail(
                micPeak = 74,
                spoolPeak = 74,
                frames = 264_864,
                written = 264_864,
                loudChunks = 0,
                chunks = 258
            )
        )
        for (line in lines) {
            assertEquals("the export must keep this line: $line", line, DiagLog.sanitize(line))
        }
    }

    @Test
    fun everyVerdictTheDiagnosisCanWriteSurvivesTheExport() {
        val cases = listOf(
            CaptureDiagnosis.Readings(2_400, 900, 20, 24),
            CaptureDiagnosis.Readings(20, 24, 2_400, 900),
            CaptureDiagnosis.Readings(2_400, 900, 2_100, 800),
            CaptureDiagnosis.Readings(20, 1_500, 20, 1_400),
            CaptureDiagnosis.Readings(20, 24, 20, 24)
        )
        for (case in cases) {
            val verdict = CaptureDiagnosis.verdict(case)
            assertEquals("the export must keep this verdict: $verdict", verdict, DiagLog.sanitize(verdict))
        }
    }

    @Test
    fun freeFormTextIsStillOmitted() {
        val leak = "the file is /storage/emulated/0/Movies/his-clip.mp4 and the words were hello"
        assertEquals("[details omitted]", DiagLog.sanitize(leak))
        assertEquals("[details omitted]", DiagLog.sanitize("mic_peak=20 and then some prose"))
    }

    @Test
    fun aLevelsLineWithoutTheNewCountersStillSurvives() {
        // The shape 0.1.36 wrote, so the older exports stay readable.
        val old = "mic_peak=78 spool_peak=78 frames=264880 written=264880"
        assertEquals(old, DiagLog.sanitize(old))
        assertTrue(DiagLog.sanitize(old).isNotEmpty())
    }
}
