package com.vanipy.bidik

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The dub screen's microphone, read twice: with no player in the process and
 * with one open. These tests pin the sentences, because the sentence is what
 * gets read in a diagnostics export at midnight.
 */
class CaptureDiagnosisTest {

    private fun readings(micNo: Int, camNo: Int, micWith: Int, camWith: Int) =
        CaptureDiagnosis.Readings(
            micWithoutPlayer = micNo,
            camcorderWithoutPlayer = camNo,
            micWithPlayer = micWith,
            camcorderWithPlayer = camWith
        )

    @Test
    fun aMicrophoneThatOnlyGoesQuietWhenAPlayerIsOpenSaysSo() {
        val verdict = CaptureDiagnosis.verdict(readings(2_400, 900, 35, 30))
        assertEquals(
            "the microphone answers with no player and goes quiet with one open",
            verdict
        )
    }

    @Test
    fun aMicrophoneThatAnswersEitherWaySaysSo() {
        val verdict = CaptureDiagnosis.verdict(readings(2_400, 900, 2_100, 800))
        assertEquals("the microphone answers with a player open and with none", verdict)
    }

    @Test
    fun aQuietMicrophoneNextToAnAnsweringCamcorderNamesTheCamcorder() {
        val verdict = CaptureDiagnosis.verdict(readings(40, 1_500, 35, 1_400))
        assertEquals(
            "the microphone is quiet both ways while the camcorder source answers",
            verdict
        )
    }

    @Test
    fun nothingAnsweringAnywhereSaysThatToo() {
        val verdict = CaptureDiagnosis.verdict(readings(40, 30, 35, 30))
        assertEquals("the microphone is quiet with a player open and with none", verdict)
    }

    @Test
    fun theExportLineCarriesAllFourNumbers() {
        val detail = CaptureDiagnosis.detail(readings(2_400, 900, 35, 30))
        for (part in listOf(
            "mic_no_player=2400",
            "camcorder_no_player=900",
            "mic_with_player=35",
            "camcorder_with_player=30"
        )) {
            assertTrue("$part missing from $detail", detail.contains(part))
        }
    }

    @Test
    fun aMicrophoneThatOnlyAnswersWhileAPlayerIsOpenSaysSo() {
        val verdict = CaptureDiagnosis.verdict(readings(40, 30, 2_400, 800))
        assertEquals("the microphone answers only while a player is open", verdict)
    }
}
