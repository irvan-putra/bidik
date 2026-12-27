package com.vanipy.bidik

import android.Manifest
import android.widget.Button
import android.widget.TextView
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
 * The microphone test's three ways of not starting.
 *
 * The test button listens for three seconds and then says what it heard. It
 * refuses while a clip is being recorded, refuses while a test is already
 * running, and asks for the microphone grant when it has none - three guards
 * that decide whether anything happens at all, and none of which had run.
 */
@RunWith(RobolectricTestRunner::class)
class TeleprompterMicTestGuardsTest {

    private fun <T> field(activity: TeleprompterActivity, name: String): T {
        val f = TeleprompterActivity::class.java.getDeclaredField(name)
        f.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        return f.get(activity) as T
    }

    private fun <T> setField(activity: TeleprompterActivity, name: String, value: T) {
        val f = TeleprompterActivity::class.java.getDeclaredField(name)
        f.isAccessible = true
        f.set(activity, value)
    }

    private fun screen(): TeleprompterActivity =
        Robolectric.buildActivity(TeleprompterActivity::class.java).setup().get()

    private fun status(activity: TeleprompterActivity): String =
        field<TextView>(activity, "statusLine").text.toString()

    @Test
    fun aMicTestIsNotStartedWhileAClipIsBeingRecorded() {
        val activity = screen()
        setField(activity, "recording", true)
        val before = status(activity)

        activity.startMicTest()

        assertEquals("a mic test must not start mid-recording", before, status(activity))
        assertTrue(
            "the mic test button must stay usable",
            field<Button>(activity, "micTestBtn").isEnabled
        )
    }

    @Test
    fun aSecondMicTestIsNotStartedWhileOneIsStillListening() {
        val activity = screen()
        val before = status(activity)
        val running = Thread { Thread.sleep(5_000) }
        running.start()
        setField(activity, "micTestThread", running)
        try {
            activity.startMicTest()

            assertEquals("a second mic test must not start", before, status(activity))
        } finally {
            running.interrupt()
        }
    }

    @Test
    fun aMicTestWithoutTheGrantAsksForTheMicrophone() {
        shadowOf(ApplicationProvider.getApplicationContext<android.app.Application>())
            .denyPermissions(Manifest.permission.RECORD_AUDIO)
        val activity = screen()
        val before = status(activity)

        activity.startMicTest()

        val asked = shadowOf(activity).lastRequestedPermission
        assertNotNull("no microphone grant was asked for", asked)
        assertTrue(
            "the microphone grant must be asked for: ${asked!!.requestedPermissions.toList()}",
            asked.requestedPermissions.contains(Manifest.permission.RECORD_AUDIO)
        )
        assertEquals(
            "the listening meter must stay hidden until the grant is given",
            android.view.View.GONE, field<android.widget.ProgressBar>(activity, "micMeter").visibility
        )
    }
}
