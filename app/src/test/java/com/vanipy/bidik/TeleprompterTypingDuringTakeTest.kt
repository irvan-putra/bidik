package com.vanipy.bidik

import android.app.Application
import android.os.Looper
import android.widget.EditText
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * The script box stays editable while a take runs, and someone typing into it
 * mid-take must not disturb the take. The text is still saved and still shows
 * on the preview; only the scroll reset is held back, because a jump to the
 * top of the script while the prompter is being read is the one thing that
 * would ruin the take.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TeleprompterTypingDuringTakeTest {

    private fun app(): Application = ApplicationProvider.getApplicationContext()

    private fun <T> field(activity: TeleprompterActivity, name: String): T {
        val f = TeleprompterActivity::class.java.getDeclaredField(name)
        f.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        return f.get(activity) as T
    }

    private fun setField(activity: TeleprompterActivity, name: String, value: Any?) {
        val f = TeleprompterActivity::class.java.getDeclaredField(name)
        f.isAccessible = true
        f.set(activity, value)
    }

    @Test
    fun typingDuringATakeKeepsTheTakeAndTheText() {
        val activity = Robolectric.buildActivity(TeleprompterActivity::class.java).setup().get()
        val scriptField = field<EditText>(activity, "scriptField")
        val preview = field<TextView>(activity, "promptText")
        setField(activity, "recording", true)

        scriptField.setText("say this slowly")

        assertTrue("typing mid-take ended the take", field<Boolean>(activity, "recording"))
        assertEquals("the script typed during a take was not saved",
            "say this slowly", TeleprompterScript.get(activity))
        assertEquals("the script typed during a take never reached the preview",
            "say this slowly", preview.text.toString())
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue("the take did not survive the main thread running", field<Boolean>(activity, "recording"))
    }
}
