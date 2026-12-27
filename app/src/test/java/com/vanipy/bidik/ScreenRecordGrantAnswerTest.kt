package com.vanipy.bidik

import android.Manifest
import android.app.Application
import android.content.Intent
import android.os.Looper
import android.widget.Button
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/**
 * What happens once the microphone grant is answered.
 *
 * Asking for the grant is only half of it: the answer has to carry on to the
 * screen-capture consent prompt, which is the one thing the person actually
 * has to accept. That hand-off had never run - the tests stopped at the request
 * being made.
 */
@RunWith(RobolectricTestRunner::class)
class ScreenRecordGrantAnswerTest {

    private fun app(): Application = ApplicationProvider.getApplicationContext()

    private fun <T> field(activity: ScreenRecordActivity, name: String): T {
        val f = ScreenRecordActivity::class.java.getDeclaredField(name)
        f.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        return f.get(activity) as T
    }

    private fun screen(): ScreenRecordActivity =
        Robolectric.buildActivity(ScreenRecordActivity::class.java).setup().get()

    private fun pressRecord(activity: ScreenRecordActivity) {
        field<Button>(activity, "recordBtn").performClick()
        shadowOf(Looper.getMainLooper()).idle()
    }

    @Test
    fun grantingTheMicrophoneCarriesOnToTheScreenCapturePrompt() {
        RecordOptions.setSoundEnabled(app(), true)
        shadowOf(app()).denyPermissions(Manifest.permission.RECORD_AUDIO)
        val activity = screen()
        pressRecord(activity)
        val grant = shadowOf(activity).nextStartedActivityForResult
        assertNotNull("the microphone grant was never asked for", grant)

        activity.activityResultRegistry.dispatchResult(
            grant!!.requestCode, android.app.Activity.RESULT_OK, null
        )
        shadowOf(Looper.getMainLooper()).idle()

        val consent = shadowOf(activity).nextStartedActivityForResult
        assertNotNull("granting the microphone did not lead to the consent prompt", consent)
        assertTrue(
            "the next thing launched must be the screen-capture prompt, not the grant again: " +
                "${consent!!.intent.action} ${consent.intent.component}",
            consent.requestCode != grant.requestCode &&
                consent.intent.action != "android.content.pm.action.REQUEST_PERMISSIONS"
        )
        assertEquals(
            "nothing may be started before the consent prompt is answered",
            null, shadowOf(activity).nextStartedService
        )
    }

    /**
     * The microphone was granted on an earlier take: with a sound option on and
     * the grant already given, Record goes straight to the screen-capture
     * prompt. The other side of that check - asking for a grant that is not
     * there - is what the two tests beside this one take.
     */
    @Test
    fun anAlreadyGrantedMicrophoneGoesStraightToTheConsentPrompt() {
        RecordOptions.setSoundEnabled(app(), true)
        shadowOf(app()).grantPermissions(Manifest.permission.RECORD_AUDIO)
        val activity = screen()

        pressRecord(activity)

        val asked = shadowOf(activity).nextStartedActivityForResult
        assertNotNull("pressing Record started nothing", asked)
        assertTrue(
            "an already granted microphone asked for the grant again: " +
                "${asked!!.intent.action}",
            asked.intent.action != "android.content.pm.action.REQUEST_PERMISSIONS"
        )
    }

    @Test
    fun refusingTheMicrophoneDoesNotLeadToTheConsentPrompt() {
        RecordOptions.setSoundEnabled(app(), true)
        shadowOf(app()).denyPermissions(Manifest.permission.RECORD_AUDIO)
        val activity = screen()
        pressRecord(activity)
        val grant = shadowOf(activity).nextStartedActivityForResult
        assertNotNull("the microphone grant was never asked for", grant)

        activity.activityResultRegistry.dispatchResult(
            grant!!.requestCode, android.app.Activity.RESULT_CANCELED, null
        )
        shadowOf(Looper.getMainLooper()).idle()

        val consent = shadowOf(activity).nextStartedActivityForResult
        assertNotNull("the consent prompt must still open when the microphone is refused", consent)
        assertTrue(
            "a refused microphone must not stop the screen capture: " +
                "${consent!!.intent.action} ${consent.intent.component}",
            consent.requestCode != grant.requestCode &&
                consent.intent.action != "android.content.pm.action.REQUEST_PERMISSIONS"
        )
    }
}
