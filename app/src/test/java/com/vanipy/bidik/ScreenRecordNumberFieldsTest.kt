package com.vanipy.bidik

import android.app.Application
import android.widget.EditText
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner

/**
 * The two number fields on the recording screen: the start delay and the
 * auto-stop.
 *
 * Both sliders have presets, and the fields beside them are there for the
 * numbers the presets do not cover. Nobody had ever typed into either one, so
 * the whole path from a typed number to the stored option had never run, nor
 * the guards that ignore a field that holds no number or a negative one.
 */
@RunWith(RobolectricTestRunner::class)
class ScreenRecordNumberFieldsTest {

    private fun app(): Application = ApplicationProvider.getApplicationContext()

    private fun <T> field(activity: ScreenRecordActivity, name: String): T {
        val f = ScreenRecordActivity::class.java.getDeclaredField(name)
        f.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        return f.get(activity) as T
    }

    private fun screen(): ScreenRecordActivity =
        Robolectric.buildActivity(ScreenRecordActivity::class.java).setup().get()

    @Test
    fun aTypedStartDelayIsStored() {
        val activity = screen()
        RecordOptions.setDelaySeconds(app(), 0)

        field<EditText>(activity, "delayField").setText("7")

        assertEquals("the typed start delay was not stored", 7, RecordOptions.delaySeconds(app()))
    }

    @Test
    fun aTypedStartDelayThatIsNotANumberIsIgnored() {
        val activity = screen()
        RecordOptions.setDelaySeconds(app(), 5)

        field<EditText>(activity, "delayField").setText("soon")

        assertEquals("a field with no number changed the delay", 5, RecordOptions.delaySeconds(app()))
    }

    @Test
    fun aNegativeStartDelayIsIgnored() {
        val activity = screen()
        RecordOptions.setDelaySeconds(app(), 5)

        field<EditText>(activity, "delayField").setText("-3")

        assertEquals("a negative delay was stored", 5, RecordOptions.delaySeconds(app()))
    }

    @Test
    fun aTypedAutoStopIsStored() {
        val activity = screen()
        RecordOptions.setAutoStopSeconds(app(), 0)

        field<EditText>(activity, "autoStopField").setText("45")

        assertEquals("the typed auto-stop was not stored", 45, RecordOptions.autoStopSeconds(app()))
    }

    @Test
    fun aTypedAutoStopThatIsNotANumberIsIgnored() {
        val activity = screen()
        RecordOptions.setAutoStopSeconds(app(), 30)

        field<EditText>(activity, "autoStopField").setText("")

        assertEquals("an empty auto-stop changed the option", 30, RecordOptions.autoStopSeconds(app()))
    }
}
