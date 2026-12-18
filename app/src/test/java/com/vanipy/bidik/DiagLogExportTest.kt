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
    fun theInputRouteSurvivesTheExport() {
        val route = AudioRoute.Snapshot(
            inputs = 2,
            selected = 15,
            bluetooth = false,
            wired = false,
            usb = false,
            sco = false,
            mode = 0,
            micMute = false,
            volume = 0,
            volumeMax = 15,
            otherRecorders = 1,
            otherSources = 1
        )
        val detail = AudioRoute.detail(route)
        assertEquals("the export must keep the route line: $detail", detail, DiagLog.sanitize(detail))
        val verdict = AudioRoute.verdict(route)
        assertEquals("the export must keep the route verdict: $verdict", verdict, DiagLog.sanitize(verdict))
    }

    @Test
    fun everyRouteVerdictSurvivesTheExport() {
        val base = AudioRoute.Snapshot(1, 15, false, false, false, false, 0, false, 5, 15, 0, 0)
        val cases = listOf(
            base.copy(micMute = true),
            base.copy(sco = true, bluetooth = true),
            base.copy(wired = true),
            base.copy(usb = true),
            base.copy(selected = 3),
            base.copy(inputs = 0),
            base
        )
        for (case in cases) {
            val verdict = AudioRoute.verdict(case)
            assertEquals("the export must keep: $verdict", verdict, DiagLog.sanitize(verdict))
        }
    }

    @Test
    fun everyMicrophoneSourceLineSurvivesTheExport() {
        val readings = listOf(
            MicDeviceProbe.Reading(MicDeviceProbe.SOURCES[1], 84, 15),
            MicDeviceProbe.Reading(MicDeviceProbe.SOURCES[2], -1, 0),
            MicDeviceProbe.Reading(MicDeviceProbe.SOURCES[5], 1_313, 7)
        )
        for (reading in readings) {
            val detail = MicDeviceProbe.detail(reading)
            assertEquals("the export must keep: $detail", detail, DiagLog.sanitize(detail))
        }
        val verdict = MicDeviceProbe.verdict(readings)
        assertEquals("the export must keep: $verdict", verdict, DiagLog.sanitize(verdict))
        val quietRoom = MicDeviceProbe.verdict(readings.map { it.copy(peak = 20) })
        assertEquals("the export must keep: $quietRoom", quietRoom, DiagLog.sanitize(quietRoom))
        val silent = MicDeviceProbe.verdict(readings.map { it.copy(peak = 0) })
        assertEquals("the export must keep: $silent", silent, DiagLog.sanitize(silent))
    }

    @Test
    fun theSpokenMeasurementSurvivesTheExport() {
        val speech = MicDeviceProbe.Speech(MicDeviceProbe.SOURCES[1], 44, 5_248, 30, 28)
        val detail = MicDeviceProbe.speechDetail(speech)
        assertEquals("the export must keep: $detail", detail, DiagLog.sanitize(detail))
        for (case in listOf(
            speech,
            speech.copy(speechPeak = 0),
            speech.copy(speechPeak = 60),
            speech.copy(speechPeak = 70)
        )) {
            val verdict = MicDeviceProbe.speechVerdict(case)
            assertEquals("the export must keep: $verdict", verdict, DiagLog.sanitize(verdict))
        }
    }

    @Test
    fun everyInputDeviceLineSurvivesTheExport() {
        val devices = listOf(
            MicDeviceProbe.Device(15, 3, "built-in mic"),
            MicDeviceProbe.Device(9, 1, "unnamed"),
            MicDeviceProbe.Device(7, 12, "buds-pro")
        )
        for (device in devices) {
            val detail = MicDeviceProbe.deviceDetail(device)
            assertEquals("the export must keep: $detail", detail, DiagLog.sanitize(detail))
        }
    }

    @Test
    fun aDeviceNameCannotSmuggleFreeTextIntoTheExport() {
        val nasty = MicDeviceProbe.Device(15, 3, "mic; /storage/emulated/0/secret.txt")
        val detail = MicDeviceProbe.deviceDetail(nasty)
        assertTrue("the name must be reduced to letters and digits: $detail",
            !detail.contains("/") && !detail.contains(";") && !detail.contains("."))
        assertEquals("and the line must still export", detail, DiagLog.sanitize(detail))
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
