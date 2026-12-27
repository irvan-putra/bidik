package com.vanipy.bidik

import android.app.Application
import android.os.SystemClock
import android.view.MotionEvent
import android.widget.SeekBar
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner

/**
 * The recording screen's sliders, dragged by a finger.
 *
 * A slider only acts on progress that came from a finger: the screen ignores
 * progress it set itself, which is what keeps a redraw from feeding back into
 * the option it just read. Setting progress in a test reports itself as not
 * from a finger, so the only honest way in is a touch - a press, a move across
 * the track and a lift.
 */
@RunWith(RobolectricTestRunner::class)
class ScreenRecordSliderDragTest {

    private fun app(): Application = ApplicationProvider.getApplicationContext()

    private fun <T> field(activity: ScreenRecordActivity, name: String): T {
        val f = ScreenRecordActivity::class.java.getDeclaredField(name)
        f.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        return f.get(activity) as T
    }

    private fun screen(): ScreenRecordActivity =
        Robolectric.buildActivity(ScreenRecordActivity::class.java).setup().get()

    private fun drag(slider: SeekBar, toFraction: Float) {
        slider.layout(0, 0, 400, 40)
        val y = slider.height / 2f
        val from = 0f
        val to = slider.width * toFraction
        val down = SystemClock.uptimeMillis()
        slider.dispatchTouchEvent(MotionEvent.obtain(down, down, MotionEvent.ACTION_DOWN, from, y, 0))
        slider.dispatchTouchEvent(MotionEvent.obtain(down, down + 10, MotionEvent.ACTION_MOVE, to, y, 0))
        slider.dispatchTouchEvent(MotionEvent.obtain(down, down + 20, MotionEvent.ACTION_UP, to, y, 0))
    }

    @Test
    fun draggingTheStartDelaySliderStoresTheChoiceItLandsOn() {
        val activity = screen()
        RecordOptions.setDelaySeconds(app(), 0)

        drag(field(activity, "delaySlider"), 1f)

        val stored = RecordOptions.delaySeconds(app())
        assertTrue(
            "a drag did not store a choice the slider offers: $stored",
            stored in RecordOptions.DELAY_CHOICES.toList() && stored != 0
        )
    }

    @Test
    fun draggingTheAutoStopSliderStoresTheChoiceItLandsOn() {
        val activity = screen()
        RecordOptions.setAutoStopSeconds(app(), 0)

        drag(field(activity, "autoStopSlider"), 1f)

        val stored = RecordOptions.autoStopSeconds(app())
        assertTrue(
            "a drag did not store a choice the slider offers: $stored",
            stored in RecordOptions.AUTOSTOP_CHOICES.toList() && stored != 0
        )
    }
}
