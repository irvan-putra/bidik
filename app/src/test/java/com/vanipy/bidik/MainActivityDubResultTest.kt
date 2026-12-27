package com.vanipy.bidik

import android.app.Activity
import android.app.Application
import android.content.Intent
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.io.File

/**
 * What the home screen says when the dub screen comes back: a save with the
 * level line, a save without one, a save whose level line is blank, a failure
 * with its reason, and a return that carries nothing at all.
 *
 * The dub screen reports through a result launcher, so nothing here reaches
 * that arm except a delivered result - the callback does not run on any other
 * path.
 */
@RunWith(RobolectricTestRunner::class)
class MainActivityDubResultTest {

    private fun screen(): MainActivity =
        Robolectric.buildActivity(MainActivity::class.java).setup().get()

    private fun recording(name: String = "take.mp4"): File {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val dir = File(app.filesDir, "recordings").apply { mkdirs() }
        return File(dir, name).apply { writeBytes(byteArrayOf(1, 2, 3, 4)) }
    }

    private fun status(activity: MainActivity): String {
        val field = MainActivity::class.java.getDeclaredField("status")
        field.isAccessible = true
        return (field.get(activity) as TextView).text.toString()
    }

    private fun setStatus(activity: MainActivity, text: String) {
        val field = MainActivity::class.java.getDeclaredField("status")
        field.isAccessible = true
        (field.get(activity) as TextView).text = text
    }

    private fun box(activity: MainActivity): LinearLayout {
        val field = MainActivity::class.java.getDeclaredField("recordingsBox")
        field.isAccessible = true
        return field.get(activity) as LinearLayout
    }

    private fun findButton(view: View, label: String): Button? {
        if (view is Button && view.text.toString() == label) return view
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                findButton(view.getChildAt(i), label)?.let { return it }
            }
        }
        return null
    }

    /** Opens the dub screen the way its button does, then hands the result back. */
    private fun returnFromDub(activity: MainActivity, data: Intent?) {
        activity.startDub(recording())
        val started = shadowOf(activity).nextStartedActivityForResult
        assertNotNull("the dub screen was never opened", started)
        assertEquals(DubActivity::class.java.name, started!!.intent.component?.className)
        activity.activityResultRegistry.dispatchResult(started.requestCode, Activity.RESULT_OK, data)
        shadowOf(Looper.getMainLooper()).idle()
    }

    @Test
    fun aSavedDubShowsItsLevelLine() {
        val activity = screen()

        returnFromDub(
            activity,
            Intent()
                .putExtra(DubActivity.EXTRA_DUBBED, "take-dubbed.mp4")
                .putExtra(DubActivity.EXTRA_LEVELS, "the voice peaks at -3 dB")
        )

        assertEquals(
            "dub saved on this phone: the voice peaks at -3 dB",
            status(activity)
        )
    }

    @Test
    fun aSavedDubWithoutALevelLineJustSaysSaved() {
        val activity = screen()

        returnFromDub(activity, Intent().putExtra(DubActivity.EXTRA_DUBBED, "take-dubbed.mp4"))

        assertEquals("dub saved on this phone", status(activity))
    }

    @Test
    fun aSavedDubWithABlankLevelLineReadsAsPlainSaved() {
        val activity = screen()

        returnFromDub(
            activity,
            Intent()
                .putExtra(DubActivity.EXTRA_DUBBED, "take-dubbed.mp4")
                .putExtra(DubActivity.EXTRA_LEVELS, "   ")
        )

        assertEquals("dub saved on this phone", status(activity))
    }

    @Test
    fun aFailedDubShowsTheReasonItGave() {
        val activity = screen()

        returnFromDub(
            activity,
            Intent().putExtra(DubActivity.EXTRA_ERROR, "the phone ran out of room")
        )

        assertEquals("the phone ran out of room", status(activity))
    }

    @Test
    fun aReturnWithNothingInItLeavesTheStatusAndRedrawsTheList() {
        val activity = screen()
        recording("fresh.mp4")
        setStatus(activity, "waiting on the dub screen")

        returnFromDub(activity, null)

        assertEquals("waiting on the dub screen", status(activity))
        assertNotNull(
            "the list must be redrawn when the dub screen comes back",
            findButton(box(activity), "Dub")
        )
    }

    @Test
    fun aReturnWithoutExtrasAtAllAlsoJustRedraws() {
        val activity = screen()
        setStatus(activity, "still here")

        returnFromDub(activity, Intent())

        assertEquals("still here", status(activity))
        assertNotNull(
            "the list must be redrawn on a result that carries no extras",
            findButton(box(activity), "Dub")
        )
    }

    @Test
    fun aSaveBeatsAnErrorWhenBothArrive() {
        val activity = screen()

        returnFromDub(
            activity,
            Intent()
                .putExtra(DubActivity.EXTRA_DUBBED, "take-dubbed.mp4")
                .putExtra(DubActivity.EXTRA_ERROR, "but this error is stale")
        )

        assertTrue(
            "a saved dub wins over an error in the same result: ${status(activity)}",
            status(activity).startsWith("dub saved on this phone")
        )
    }
}
