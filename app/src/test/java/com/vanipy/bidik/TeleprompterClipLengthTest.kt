package com.vanipy.bidik

import android.app.AlertDialog
import android.app.Application
import android.content.DialogInterface
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlertDialog

/**
 * The clip length: the dialog that takes a number, the quick choices in it,
 * the range it is held inside, and the two places that must not change it
 * while a clip is running.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TeleprompterClipLengthTest {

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

    private fun screen(): TeleprompterActivity =
        Robolectric.buildActivity(TeleprompterActivity::class.java).setup().get()

    private fun latestDialog(): AlertDialog = ShadowAlertDialog.getLatestAlertDialog()

    /**
     * The number field inside the dialog's column: the column is the view the
     * screen hands to `setView`, and its middle child is the field.
     */
    private fun typedField(dialog: AlertDialog): EditText {
        fun columnOf(v: View): ViewGroup? = when {
            v is ViewGroup && v.childCount == 3 && v.getChildAt(1) is EditText -> v
            v is ViewGroup -> (0 until v.childCount).firstNotNullOfOrNull { columnOf(v.getChildAt(it)) }
            else -> null
        }
        val column = columnOf(dialog.window!!.decorView) ?: error("no column in the dialog")
        return column.getChildAt(1) as EditText
    }

    @Test
    fun theDialogOffersTheQuickLengths() {
        val activity = screen()
        activity.showClipLengthDialog()
        val dialog = latestDialog()
        val field = typedField(dialog)
        val row = (field.parent as ViewGroup).getChildAt(2) as LinearLayout
        assertTrue("the quick choices are missing", row.childCount > 0)

        row.getChildAt(0).performClick()

        assertTrue("a quick choice did not fill the field", field.text.toString().isNotEmpty())
    }

    @Test
    fun aClipLengthIsHeldInsideItsRange() {
        val activity = screen()

        activity.setClipSeconds(1)
        assertEquals(
            "a clip shorter than the minimum was accepted",
            TeleprompterScript.MIN_CLIP_SECONDS * 1_000L,
            field<Long>(activity, "clipMs")
        )

        activity.setClipSeconds(9_999)
        assertEquals(
            "a clip longer than the maximum was accepted",
            TeleprompterScript.MAX_CLIP_SECONDS * 1_000L,
            field<Long>(activity, "clipMs")
        )
    }

    @Test
    fun aClipLengthCannotChangeDuringAClip() {
        val activity = screen()
        val before = field<Long>(activity, "clipMs")
        setField(activity, "recording", true)

        activity.setClipSeconds(30)
        activity.showClipLengthDialog()

        assertEquals("the clip length changed during a clip", before, field<Long>(activity, "clipMs"))
        assertEquals("the dialog opened during a clip", null, ShadowAlertDialog.getLatestAlertDialog())
    }

    @Test
    fun snappingLeftPutsTheBlockAtTheEdge() {
        val activity = screen()
        setField(activity, "overlayOffsetX", 240)

        activity.snapToLeft()

        assertEquals("the block was not moved to the left edge", 0, field<Int>(activity, "overlayOffsetX"))
    }

    @Test
    fun theRecBadgeShowsOnlyWhileRecordingWithTheControlsHidden() {
        val activity = screen()
        val badge = field<TextView>(activity, "recBadge")
        val update = TeleprompterActivity::class.java.getDeclaredMethod("updateRecBadge", Long::class.java)
        update.isAccessible = true

        update.invoke(activity, 5_000L)
        assertEquals("the badge showed with nothing recording", View.GONE, badge.visibility)

        setField(activity, "recording", true)
        update.invoke(activity, 5_000L)
        assertEquals("the badge stayed hidden with the controls showing", View.GONE, badge.visibility)

        val hide = TeleprompterActivity::class.java.getDeclaredMethod("hideControls")
        hide.isAccessible = true
        hide.invoke(activity)
        update.invoke(activity, 5_000L)
        assertEquals("the badge did not appear during a clip", View.VISIBLE, badge.visibility)
        assertTrue("the badge does not show the seconds left: ${badge.text}",
            badge.text.toString().contains("s"))
    }
}
