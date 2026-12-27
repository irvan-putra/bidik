package com.vanipy.bidik

import android.app.Activity
import android.content.Intent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The four decisions the record screen makes on its own, away from the views
 * that trigger them: whether a consent result starts a recording, what a
 * service broadcast puts on the status line, whether the chosen sound options
 * need the microphone permission, and whether a slider change came from a
 * person.
 *
 * They are here rather than on a device because the device cannot produce
 * every case: the consent dialog never answers yes without a token, the
 * service never broadcasts a state it does not define, and a real drag cannot
 * be made to land inside the screen's own programmatic update.
 */
@RunWith(RobolectricTestRunner::class)
class ScreenRecordDecisionsTest {

    private val token = Intent("android.media.projection.MediaProjectionService")

    @Test
    fun aConsentThatSaysYesWithATokenStartsTheRecording() {
        assertTrue(ScreenRecordActivity.consentGranted(Activity.RESULT_OK, token))
    }

    @Test
    fun aConsentThatSaysYesWithoutATokenStartsNothing() {
        assertFalse(ScreenRecordActivity.consentGranted(Activity.RESULT_OK, null))
    }

    @Test
    fun aRefusedConsentStartsNothingEvenWithDataAttached() {
        assertFalse(ScreenRecordActivity.consentGranted(Activity.RESULT_CANCELED, token))
    }

    @Test
    fun aRefusedConsentWithNoDataStartsNothing() {
        assertFalse(ScreenRecordActivity.consentGranted(Activity.RESULT_CANCELED, null))
    }

    @Test
    fun aCountdownSaysHowLongIsLeft() {
        assertEquals(
            "recording starts in 3s - switch to the screen to share",
            ScreenRecordActivity.statusTextFor(
                ScreenRecordService.STATE_STARTING, "before", remainingSec = 3, soundMissing = false
            )
        )
    }

    @Test
    fun aCountdownWithNoSecondsLeftSaysItIsPreparing() {
        assertEquals(
            "preparing the recorder...",
            ScreenRecordActivity.statusTextFor(
                ScreenRecordService.STATE_STARTING, "before", remainingSec = 0, soundMissing = false
            )
        )
    }

    @Test
    fun recordingWithoutTheChosenSoundSaysSo() {
        assertEquals(
            "recording without the sound you chose (see the notification)",
            ScreenRecordActivity.statusTextFor(
                ScreenRecordService.STATE_RECORDING, "before", remainingSec = -1, soundMissing = true
            )
        )
    }

    @Test
    fun recordingWithTheChosenSoundSaysStopFromHere() {
        assertEquals(
            "recording the screen... stop from the notification or here",
            ScreenRecordActivity.statusTextFor(
                ScreenRecordService.STATE_RECORDING, "before", remainingSec = -1, soundMissing = false
            )
        )
    }

    @Test
    fun theThreeFinalStatesEachSayWhatHappened() {
        assertEquals(
            "recording saved on this phone",
            ScreenRecordActivity.statusTextFor(
                ScreenRecordService.STATE_SAVED, "before", remainingSec = -1, soundMissing = false
            )
        )
        assertEquals(
            "screen recording failed or was empty",
            ScreenRecordActivity.statusTextFor(
                ScreenRecordService.STATE_FAILED, "before", remainingSec = -1, soundMissing = false
            )
        )
        assertEquals(
            "recording canceled before it started",
            ScreenRecordActivity.statusTextFor(
                ScreenRecordService.STATE_CANCELED, "before", remainingSec = -1, soundMissing = false
            )
        )
    }

    @Test
    fun aStateThisScreenDoesNotKnowLeavesTheLineAlone() {
        assertEquals(
            "before",
            ScreenRecordActivity.statusTextFor(
                "a state the service has not sent yet", "before", remainingSec = -1, soundMissing = false
            )
        )
        assertEquals(
            "before",
            ScreenRecordActivity.statusTextFor(null, "before", remainingSec = -1, soundMissing = false)
        )
    }

    @Test
    fun theMicrophoneIsWantedWhenEitherSoundOptionIsOn() {
        assertTrue(ScreenRecordActivity.wantsAudio(sound = true, mic = false))
        assertTrue(ScreenRecordActivity.wantsAudio(sound = false, mic = true))
        assertTrue(ScreenRecordActivity.wantsAudio(sound = true, mic = true))
        assertFalse(ScreenRecordActivity.wantsAudio(sound = false, mic = false))
    }

    @Test
    fun aSliderChangeCountsOnlyWhenAPersonMovedIt() {
        assertTrue(ScreenRecordActivity.sliderStepApplies(fromUser = true, updating = false))
        assertFalse(ScreenRecordActivity.sliderStepApplies(fromUser = true, updating = true))
        assertFalse(ScreenRecordActivity.sliderStepApplies(fromUser = false, updating = true))
        assertFalse(ScreenRecordActivity.sliderStepApplies(fromUser = false, updating = false))
    }
}
