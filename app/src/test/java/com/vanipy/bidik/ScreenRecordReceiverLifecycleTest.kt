package com.vanipy.bidik

import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

/**
 * Whether the recording screen is listening for the service's status, and what
 * it takes back when it goes away.
 *
 * The screen registers while it is being built and gives the registration back
 * when it is destroyed. What is counted here is the registration itself, not a
 * flag beside it: a flag can say the right thing while the receiver is gone.
 */
@RunWith(RobolectricTestRunner::class)
class ScreenRecordReceiverLifecycleTest {

    private fun registered(): Int =
        shadowOf(RuntimeEnvironment.getApplication()).registeredReceivers.size

    @Test
    fun theScreenIsListeningOnceItIsUp() {
        Robolectric.buildActivity(ScreenRecordActivity::class.java).setup()

        assertEquals("a screen that is up must be listening for the service", 1, registered())
    }

    @Test
    fun destroyingTheScreenTakesTheRegistrationBack() {
        val controller = Robolectric.buildActivity(ScreenRecordActivity::class.java).setup()

        controller.destroy()

        assertEquals("a destroyed screen must not still be listening", 0, registered())
    }
}
