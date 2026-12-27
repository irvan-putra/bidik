package com.vanipy.bidik

import android.Manifest
import android.app.Activity
import android.app.Application
import android.content.Intent
import android.os.Looper
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowAlertDialog

/**
 * What the record button does, and what the screen says when the consent
 * prompt comes back.
 *
 * The recording screen's tests so far render it and read its panel. The button
 * itself, the microphone grant it asks for first, and both answers to the
 * screen-capture consent prompt - the phone's own dialog - had never run.
 */
@RunWith(RobolectricTestRunner::class)
class ScreenRecordConsentTest {

    private fun app(): Application = ApplicationProvider.getApplicationContext()

    private fun <T> field(activity: ScreenRecordActivity, name: String): T {
        val f = ScreenRecordActivity::class.java.getDeclaredField(name)
        f.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        return f.get(activity) as T
    }

    private fun screen(): ScreenRecordActivity =
        Robolectric.buildActivity(ScreenRecordActivity::class.java).setup().get()

    private fun status(activity: ScreenRecordActivity): String =
        field<TextView>(activity, "status").text.toString()

    private fun pressRecord(activity: ScreenRecordActivity) {
        field<android.widget.Button>(activity, "recordBtn").performClick()
        shadowOf(Looper.getMainLooper()).idle()
    }

    /** Hands the screen-capture prompt's answer back the way the phone does. */
    private fun answerConsent(activity: ScreenRecordActivity, code: Int, data: Intent?) {
        val started = shadowOf(activity).nextStartedActivityForResult
        assertNotNull("the consent prompt was never opened", started)
        activity.activityResultRegistry.dispatchResult(started!!.requestCode, code, data)
        shadowOf(Looper.getMainLooper()).idle()
    }

    @Test
    fun theRecordButtonWithNoAudioWantedAsksForNothingAndOpensTheConsentPrompt() {
        RecordOptions.setSoundEnabled(app(), false)
        RecordOptions.setMicEnabled(app(), false)
        shadowOf(app()).denyPermissions(Manifest.permission.RECORD_AUDIO)
        val activity = screen()

        pressRecord(activity)

        assertNull(
            "a recording with no audio must not ask for the microphone",
            shadowOf(activity).lastRequestedPermission
        )
        val started = shadowOf(activity).nextStartedActivityForResult
        assertNotNull("the consent prompt was never opened", started)
        assertNotEquals(
            "the grant must not be asked for when no audio is wanted",
            "android.content.pm.action.REQUEST_PERMISSIONS", started!!.intent.action
        )
    }

    @Test
    fun theRecordButtonAsksForTheMicrophoneBeforeTheConsentPrompt() {
        RecordOptions.setSoundEnabled(app(), true)
        shadowOf(app()).denyPermissions(Manifest.permission.RECORD_AUDIO)
        val activity = screen()

        pressRecord(activity)

        val asked = shadowOf(activity).lastRequestedPermission
        assertNotNull("no permission was asked for", asked)
        assertTrue(
            "the microphone grant must be asked for before consent: ${asked!!.requestedPermissions.toList()}",
            asked.requestedPermissions.contains(Manifest.permission.RECORD_AUDIO)
        )
        val started = shadowOf(activity).nextStartedActivityForResult
        assertNotNull("the grant was asked for but nothing was launched", started)
        assertEquals(
            "the consent prompt must wait for the grant, so the only thing launched is the grant",
            "android.content.pm.action.REQUEST_PERMISSIONS", started!!.intent.action
        )
    }

    @Test
    fun aGrantedConsentStartsTheRecorder() {
        RecordOptions.setSoundEnabled(app(), true)
        shadowOf(app()).grantPermissions(Manifest.permission.RECORD_AUDIO)
        val activity = screen()

        pressRecord(activity)
        answerConsent(activity, Activity.RESULT_OK, Intent().putExtra("resultData", "projection"))

        val service = shadowOf(activity).nextStartedService
        assertNotNull("the recorder was never started", service)
        assertEquals(ScreenRecordService.ACTION_START, service!!.action)
        assertTrue(
            "the screen must say it is recording: ${status(activity)}",
            status(activity).contains("recording the screen")
        )
    }

    @Test
    fun aRefusedConsentSaysNothingWasRecorded() {
        RecordOptions.setSoundEnabled(app(), true)
        shadowOf(app()).grantPermissions(Manifest.permission.RECORD_AUDIO)
        val activity = screen()

        pressRecord(activity)
        answerConsent(activity, Activity.RESULT_CANCELED, null)

        assertEquals(
            "screen recording not started: consent not granted",
            status(activity)
        )
        assertEquals(
            "nothing may be started when consent was refused",
            null, shadowOf(activity).nextStartedService
        )
    }
}
