package com.vanipy.bidik

import android.app.Application
import android.widget.Switch
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The option switches on the recording screen, flipped.
 *
 * Every option on that screen is a switch the person flips: hide the system
 * bars, capture game sound, use the microphone, record motion, the touch dot,
 * shake to stop. The screen reads each one back when it redraws, so a switch
 * that stopped reaching its stored option would look right and do nothing.
 * Nothing had ever flipped one.
 */
@RunWith(RobolectricTestRunner::class)
class ScreenRecordOptionSwitchesTest {

    private fun app(): Application = ApplicationProvider.getApplicationContext()

    private fun <T> field(activity: ScreenRecordActivity, name: String): T {
        val f = ScreenRecordActivity::class.java.getDeclaredField(name)
        f.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        return f.get(activity) as T
    }

    private fun screen(): ScreenRecordActivity =
        Robolectric.buildActivity(ScreenRecordActivity::class.java).setup().get()

    private fun flip(activity: ScreenRecordActivity, fieldName: String, on: Boolean) {
        val switch: Switch? = field(activity, fieldName)
        requireNotNull(switch) { "the screen has no $fieldName" }
        switch.isChecked = on
    }

    @Test
    fun hidingTheSystemBarsIsStored() {
        val activity = screen()
        RecordOptions.setBarsHidden(app(), false)

        flip(activity, "barsSwitch", true)

        assertEquals("the bars switch did not reach its option", true, RecordOptions.barsHidden(app()))
    }

    @Test
    fun theMicrophoneSwitchIsStored() {
        val activity = screen()
        RecordOptions.setMicEnabled(app(), false)

        flip(activity, "micSwitch", true)

        assertEquals("the microphone switch did not reach its option", true, RecordOptions.micEnabled(app()))
    }

    @Test
    fun theMotionSwitchIsStored() {
        val activity = screen()
        RecordOptions.setMotionEnabled(app(), false)

        flip(activity, "motionSwitch", true)

        assertEquals("the motion switch did not reach its option", true, RecordOptions.motionEnabled(app()))
    }

    @Test
    fun theTouchDotSwitchIsStored() {
        val activity = screen()
        RecordOptions.setDotEnabled(app(), false)

        flip(activity, "dotSwitch", true)

        assertEquals("the touch dot switch did not reach its option", true, RecordOptions.dotEnabled(app()))
    }

    @Test
    fun theShakeSwitchIsStored() {
        val activity = screen()
        RecordOptions.setShakeEnabled(app(), false)

        flip(activity, "shakeSwitch", true)

        assertEquals("the shake switch did not reach its option", true, RecordOptions.shakeEnabled(app()))
    }

    /**
     * Game sound is offered only from Android 10 up, where the platform can
     * capture app audio. Both arms are driven here rather than skipped: on a
     * device that offers it the switch is on the screen and reaches the option,
     * and on one that does not the switch is absent and the option stays off
     * even when something writes it.
     */
    @Test
    @Config(sdk = [34])
    fun aDeviceThatCanCaptureAppSoundOffersTheSwitchAndStoresIt() {
        val activity = screen()
        RecordOptions.setSoundEnabled(app(), false)
        assertNotNull("a device that can capture app sound offers no switch", field<Switch?>(activity, "soundSwitch"))

        flip(activity, "soundSwitch", true)

        assertEquals("the game sound switch did not reach its option", true, RecordOptions.soundEnabled(app()))
    }

    @Test
    @Config(sdk = [28])
    fun aDeviceThatCannotCaptureAppSoundOffersNoSwitchAndStaysOff() {
        val activity = screen()
        RecordOptions.setSoundEnabled(app(), false)

        assertNull("a device that cannot capture app sound must not offer the switch",
            field<Switch?>(activity, "soundSwitch"))

        RecordOptions.setSoundEnabled(app(), true)

        assertEquals("an option the device cannot honour must read back off",
            false, RecordOptions.soundEnabled(app()))
    }
}
