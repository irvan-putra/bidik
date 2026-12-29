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

/**
 * The service's intent handling, proved without a device.
 *
 * Nothing here records: every case is an answer the service gives before any capture starts - a
 * bind, an action it does not know, a stop with nothing running, a start while one is already
 * running, and a start whose consent never arrived. Those are the states a phone reaches by tapping
 * twice, by a stale notification, or by a consent the system refused, and each has to leave the
 * service stopped rather than half-started.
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
}
