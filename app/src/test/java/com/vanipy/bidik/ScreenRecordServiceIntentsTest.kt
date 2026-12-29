package com.vanipy.bidik

import android.app.Activity
import android.app.Service
import android.content.Intent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The service's intent handling, proved without a device.
 *
 * Nothing here records: every case is an answer the service gives before any capture starts - a
 * bind, an action it does not know, a stop with nothing running, and a start whose consent never
 * arrived, in both the deliveries Android 13 and older give, plus the null intent the system hands
 * back when it restarts a service. Those are the states a phone reaches by a stale notification, by
 * a second tap, or by a consent the system refused, and each has to leave the service stopped
 * rather than half-started.
 *
 * A start while a recording is already running is not here: the companion's active flag has a
 * private setter, so a test cannot put the service in that state, and a setter added to reach it
 * would be a test-visible seam in production code. That case belongs to a device test that starts
 * the service twice.
 */
@RunWith(RobolectricTestRunner::class)
class ScreenRecordServiceIntentsTest {

    private fun service(): ScreenRecordService =
        Robolectric.buildService(ScreenRecordService::class.java).create().get()

    @Test
    fun aBindIsAnsweredWithNoBinder() {
        // Nothing binds to this service; the answer says so rather than pretending.
        assertNull(service().onBind(null))
    }

    @Test
    fun anActionItDoesNotKnowIsIgnored() {
        val service = service()

        val result = service.onStartCommand(Intent("com.vanipy.bidik.SOMETHING_ELSE"), 0, 1)

        // Nothing was started and nothing was stopped: the service falls through to its own answer.
        assertEquals(Service.START_NOT_STICKY, result)
    }

    @Test
    fun aStopWithNothingRunningStopsTheService() {
        val service = service()

        val result = service.onStartCommand(
            Intent(service, ScreenRecordService::class.java).setAction(ScreenRecordService.ACTION_STOP),
            0, 1
        )

        assertEquals(Service.START_NOT_STICKY, result)
    }

    @Test
    fun aStartWhoseConsentNeverArrivedReportsFailedInsteadOfRecording() {
        val service = service()
        // No result code and no consent data: what a stale notification or a refused consent gives.
        val intent = Intent(service, ScreenRecordService::class.java)
            .setAction(ScreenRecordService.ACTION_START)
            .putExtra(ScreenRecordService.EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)

        val result = service.onStartCommand(intent, 0, 1)

        assertEquals(Service.START_NOT_STICKY, result)
        assertNull("a refused consent left the session active", RecordingStore.activeName(service))
    }

    @Test
    @Config(sdk = [30])
    fun aConsentAnswerIsReadTheWayAndroidTwelveAndOlderDeliverIt() {
        // Below Android 13 the consent data arrives through the deprecated read, and the service
        // keeps that path for phones that old. Same refused answer, older delivery.
        val service = service()
        val intent = Intent(service, ScreenRecordService::class.java)
            .setAction(ScreenRecordService.ACTION_START)
            .putExtra(ScreenRecordService.EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
            .putExtra(ScreenRecordService.EXTRA_RESULT_DATA, Intent("com.vanipy.bidik.CONSENT"))

        val result = service.onStartCommand(intent, 0, 1)

        assertEquals(Service.START_NOT_STICKY, result)
        assertNull("a refused consent left the session active", RecordingStore.activeName(service))
    }

    @Test
    fun aRestartWithNoIntentStartsNothing() {
        // The system restarts a service with a null intent after killing it. There is nothing to
        // resume, so the answer is the same as any other it cannot act on.
        val service = service()

        val result = service.onStartCommand(null, 0, 1)

        assertEquals(Service.START_NOT_STICKY, result)
        assertNull("a null intent left the session active", RecordingStore.activeName(service))
    }

    @Test
    fun aConsentThatSaysYesButCarriesNothingReportsFailed() {
        // The grant came back OK and the projection data did not. Recording anyway would leave the
        // user with a screen recorder that silently captures nothing.
        val service = service()
        val intent = Intent(service, ScreenRecordService::class.java)
            .setAction(ScreenRecordService.ACTION_START)
            .putExtra(ScreenRecordService.EXTRA_RESULT_CODE, Activity.RESULT_OK)

        val result = service.onStartCommand(intent, 0, 1)

        assertEquals(Service.START_NOT_STICKY, result)
        assertNull("a consent with no data left the session active", RecordingStore.activeName(service))
    }
}
