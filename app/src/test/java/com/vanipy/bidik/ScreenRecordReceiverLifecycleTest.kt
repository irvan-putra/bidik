package com.vanipy.bidik

import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner

/**
 * Whether the recording screen is listening for the service's status, and what
 * it takes back when it goes away.
 *
 * The screen registers for those broadcasts while it is being built and gives
 * the registration back when it is destroyed. Both halves are plain state, and
 * a screen that never registered has nothing to give back - which used to be a
 * swallowed exception rather than a decision.
 */
@RunWith(RobolectricTestRunner::class)
class ScreenRecordReceiverLifecycleTest {

    private fun <T> field(activity: ScreenRecordActivity, name: String): T {
        val f = ScreenRecordActivity::class.java.getDeclaredField(name)
        f.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        return f.get(activity) as T
    }

    @Test
    fun theScreenIsListeningOnceItIsUp() {
        val activity = Robolectric.buildActivity(ScreenRecordActivity::class.java).setup().get()

        assertEquals(
            "a screen that is up must be listening for the service",
            true, field<Boolean>(activity, "receiverRegistered")
        )
    }

    @Test
    fun destroyingTheScreenTakesTheRegistrationBack() {
        val controller = Robolectric.buildActivity(ScreenRecordActivity::class.java).setup()

        controller.destroy()

        assertEquals(
            "a destroyed screen must not still claim to be listening",
            false, field<Boolean>(controller.get(), "receiverRegistered")
        )
    }
}
