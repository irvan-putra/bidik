package com.vanipy.bidik

import android.os.SystemClock
import android.view.MotionEvent
import android.widget.SeekBar
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The recording screen's sliders dragged on a real phone.
 *
 * The JVM test drives the same touches against Robolectric's SeekBar, which is
 * not the widget a phone runs. This one drags the real widget on a device and
 * checks the option it stores is one the slider offers - so it fails if the
 * real slider stops reporting a drag as coming from a finger, which is the one
 * thing the JVM test cannot say.
 *
 * Written without an emulator to hand: the CI emulator job is what proves it.
 */
@RunWith(AndroidJUnit4::class)
class ScreenRecordSliderDragDeviceTest {

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    private fun drag(scenario: ActivityScenario<ScreenRecordActivity>, fieldName: String) {
        scenario.onActivity { activity ->
            val f = ScreenRecordActivity::class.java.getDeclaredField(fieldName)
            f.isAccessible = true
            val slider = f.get(activity) as SeekBar
            val y = slider.height / 2f
            val to = slider.width * 0.9f
            val down = SystemClock.uptimeMillis()
            slider.dispatchTouchEvent(MotionEvent.obtain(down, down, MotionEvent.ACTION_DOWN, 0f, y, 0))
            slider.dispatchTouchEvent(
                MotionEvent.obtain(down, down + 10, MotionEvent.ACTION_MOVE, to, y, 0)
            )
            slider.dispatchTouchEvent(
                MotionEvent.obtain(down, down + 20, MotionEvent.ACTION_UP, to, y, 0)
            )
        }
    }

    @Test
    fun aRealDragOnTheStartDelaySliderStoresTheChoiceItLandsOn() {
        RecordOptions.setDelaySeconds(context, 0)
        ActivityScenario.launch(ScreenRecordActivity::class.java).use { scenario ->
            drag(scenario, "delaySlider")
        }

        val stored = RecordOptions.delaySeconds(context)
        assertTrue(
            "a real drag did not store a choice the slider offers: $stored",
            stored in RecordOptions.DELAY_CHOICES.toList() && stored != 0
        )
    }

    @Test
    fun aRealDragOnTheAutoStopSliderStoresTheChoiceItLandsOn() {
        RecordOptions.setAutoStopSeconds(context, 0)
        ActivityScenario.launch(ScreenRecordActivity::class.java).use { scenario ->
            drag(scenario, "autoStopSlider")
        }

        val stored = RecordOptions.autoStopSeconds(context)
        assertTrue(
            "a real drag did not store a choice the slider offers: $stored",
            stored in RecordOptions.AUTOSTOP_CHOICES.toList() && stored != 0
        )
    }
}
