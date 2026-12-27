package com.vanipy.bidik

import android.app.AlertDialog
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowAlertDialog

/**
 * The clip-length dialog's Set button, pressed.
 *
 * The existing tests press a quick choice and read the field it fills, so the
 * dialog's own Set button - the way a typed length becomes the clip's length -
 * had never run. A typed length goes through setClipSeconds, which holds it
 * inside the range, and anything that is not a number leaves the length alone.
 */
@RunWith(RobolectricTestRunner::class)
class TeleprompterClipLengthSetButtonTest {

    private fun <T> field(activity: TeleprompterActivity, name: String): T {
        val f = TeleprompterActivity::class.java.getDeclaredField(name)
        f.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        return f.get(activity) as T
    }

    private fun screen(): TeleprompterActivity =
        Robolectric.buildActivity(TeleprompterActivity::class.java).setup().get()

    /** Every text field in the dialog; the Set button reads the one it was built with. */
    private fun typedFields(dialog: AlertDialog): List<EditText> {
        val found = mutableListOf<EditText>()
        fun walk(v: View) {
            if (v is EditText) found.add(v)
            if (v is ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i))
        }
        walk(dialog.window!!.decorView)
        return found
    }

    /** The dialog's own Set button, pressed the way the shadow dispatches a tap. */
    private fun pressSet(dialog: AlertDialog) {
        val button = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
        assertNotNull("the dialog has no Set button", button)
        assertTrue(
            "not the clip-length dialog: title=${shadowOf(dialog).title} button=${button.text}",
            shadowOf(dialog).title?.toString() == "Clip length" && button.text.toString() == "Set"
        )
        button.performClick()
        shadowOf(android.os.Looper.getMainLooper()).idle()
    }

    private fun type(dialog: AlertDialog, text: String) {
        val fields = typedFields(dialog)
        assertTrue("the dialog has no number field", fields.isNotEmpty())
        for (f in fields) f.setText(text)
    }

    @Test
    fun aTypedLengthIsAppliedWhenSetIsPressed() {
        val activity = screen()
        activity.showClipLengthDialog()
        val dialog = ShadowAlertDialog.getLatestAlertDialog()
        assertNotNull("the clip-length dialog did not open", dialog)
        type(dialog!!, "45")

        pressSet(dialog)

        assertEquals(
            "the typed length was not applied",
            45_000L, field<Long>(activity, "clipMs")
        )
    }

    @Test
    fun aLengthThatIsNotANumberLeavesTheClipAsItWas() {
        val activity = screen()
        val before = field<Long>(activity, "clipMs")
        activity.showClipLengthDialog()
        val dialog = ShadowAlertDialog.getLatestAlertDialog()
        assertNotNull("the clip-length dialog did not open", dialog)
        type(dialog!!, "half a minute")

        pressSet(dialog)

        assertEquals(
            "a length that is not a number must leave the clip alone",
            before, field<Long>(activity, "clipMs")
        )
    }

    @Test
    fun aTypedLengthBeyondTheRangeIsHeldInsideIt() {
        val activity = screen()
        activity.showClipLengthDialog()
        val dialog = ShadowAlertDialog.getLatestAlertDialog()
        assertNotNull("the clip-length dialog did not open", dialog)
        type(dialog!!, "9999")

        pressSet(dialog)

        assertEquals(
            "a length past the maximum was accepted",
            TeleprompterScript.MAX_CLIP_SECONDS * 1_000L,
            field<Long>(activity, "clipMs")
        )
    }
}
