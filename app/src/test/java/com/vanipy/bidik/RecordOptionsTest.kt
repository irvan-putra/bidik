package com.vanipy.bidik

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The saved recording options: every default, every round trip, and the
 * two places where the stored value is not taken at face value - a
 * negative number is read as zero, and the app-sound toggle reports off
 * on a phone that cannot capture playback.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RecordOptionsTest {

    private fun context(): Context = ApplicationProvider.getApplicationContext()

    @Test
    fun aFreshInstallHasTheDocumentedDefaults() {
        val context = context()

        assertEquals(3, RecordOptions.delaySeconds(context))
        assertEquals(0, RecordOptions.autoStopSeconds(context))
        assertFalse(RecordOptions.barsHidden(context))
        assertFalse(RecordOptions.micEnabled(context))
        assertFalse(RecordOptions.motionEnabled(context))
        assertFalse(RecordOptions.dotEnabled(context))
        assertFalse(RecordOptions.shakeEnabled(context))
        assertFalse(RecordOptions.soundEnabled(context))
        assertFalse(RecordOptions.dubSoundAudible(context))
        assertTrue(RecordOptions.dubBoost(context))
    }

    @Test
    fun everyChoiceIsRemembered() {
        val context = context()

        RecordOptions.setDelaySeconds(context, 10)
        RecordOptions.setAutoStopSeconds(context, 60)
        RecordOptions.setBarsHidden(context, true)
        RecordOptions.setMicEnabled(context, true)
        RecordOptions.setMotionEnabled(context, true)
        RecordOptions.setDotEnabled(context, true)
        RecordOptions.setShakeEnabled(context, true)
        RecordOptions.setSoundEnabled(context, true)
        RecordOptions.setDubSoundAudible(context, true)
        RecordOptions.setDubBoost(context, false)

        assertEquals(10, RecordOptions.delaySeconds(context))
        assertEquals(60, RecordOptions.autoStopSeconds(context))
        assertTrue(RecordOptions.barsHidden(context))
        assertTrue(RecordOptions.micEnabled(context))
        assertTrue(RecordOptions.motionEnabled(context))
        assertTrue(RecordOptions.dotEnabled(context))
        assertTrue(RecordOptions.shakeEnabled(context))
        assertTrue(RecordOptions.soundEnabled(context))
        assertTrue(RecordOptions.dubSoundAudible(context))
        assertFalse(RecordOptions.dubBoost(context))
    }

    @Test(expected = IllegalArgumentException::class)
    fun aNegativeDelayIsRefused() {
        RecordOptions.setDelaySeconds(context(), -1)
    }

    @Test(expected = IllegalArgumentException::class)
    fun aNegativeAutoStopIsRefused() {
        RecordOptions.setAutoStopSeconds(context(), -1)
    }

    @Test
    fun aStoredNegativeNumberIsReadAsZero() {
        val context = context()
        // Older builds allowed any number through the same keys.
        context.getSharedPreferences("record_options", Context.MODE_PRIVATE)
            .edit()
            .putInt("delay_sec", -5)
            .putInt("autostop_sec", -30)
            .commit()

        assertEquals(0, RecordOptions.delaySeconds(context))
        assertEquals(0, RecordOptions.autoStopSeconds(context))
    }

    @Test
    fun aValueOutsideTheChoicesCyclesFromTheFirst() {
        assertEquals(0, RecordOptions.nextChoice(RecordOptions.DELAY_CHOICES, 7))
        assertEquals(3, RecordOptions.nextChoice(RecordOptions.DELAY_CHOICES, 0))
        assertEquals(0, RecordOptions.nextChoice(RecordOptions.DELAY_CHOICES, 10))
        assertEquals(300, RecordOptions.nextChoice(RecordOptions.AUTOSTOP_CHOICES, 120))
        assertEquals(15, RecordOptions.nextChoice(RecordOptions.AUTOSTOP_CHOICES, 0))
    }

    @Test
    fun cyclingWritesTheNextValueBack() {
        val context = context()

        assertEquals(5, RecordOptions.cycleDelay(context))
        assertEquals(5, RecordOptions.delaySeconds(context))
        assertEquals(15, RecordOptions.cycleAutoStop(context))
        assertEquals(15, RecordOptions.autoStopSeconds(context))
    }

    @Test
    fun theLabelsSayOffAndTheUnitThatFits() {
        assertEquals("off", RecordOptions.delayLabel(0))
        assertEquals("5s", RecordOptions.delayLabel(5))
        assertEquals("off", RecordOptions.autoStopLabel(0))
        assertEquals("30s", RecordOptions.autoStopLabel(30))
        assertEquals("1m", RecordOptions.autoStopLabel(60))
        assertEquals("2m", RecordOptions.autoStopLabel(120))
        assertEquals("5m", RecordOptions.autoStopLabel(300))
    }

    @Test
    fun appSoundIsSupportedOnAndroidTenAndLater() {
        assertTrue(RecordOptions.soundSupported())
    }

    @Test
    @Config(sdk = [28])
    fun appSoundReportsOffOnAPhoneThatCannotCaptureIt() {
        val context = context()
        RecordOptions.setSoundEnabled(context, true)

        assertFalse(RecordOptions.soundSupported())
        assertFalse("the stored yes does not survive an unsupported phone",
            RecordOptions.soundEnabled(context))
    }
}
