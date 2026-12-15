package com.vanipy.bidik

import android.Manifest
import android.app.Application
import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.FileOutputStream

/**
 * The clip is for a video someone else will cut, so it is recorded wide by
 * default and the script has to stay readable in a wide frame. Rendering
 * here is real Skia drawing of the real view tree; the camera image itself
 * is absent because the host has no camera.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TeleprompterFormatTest {

    private val script = "Merry Christmas from Jakarta. I am building " +
        "small tools on my phone this month, and this clip is the first one " +
        "recorded with the words right here on the screen."

    private fun launch(): TeleprompterActivity {
        val app = ApplicationProvider.getApplicationContext<Application>()
        shadowOf(app).grantPermissions(
            Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO
        )
        return Robolectric.buildActivity(TeleprompterActivity::class.java).setup().get()
    }

    @Test
    fun theDefaultFormatIsHorizontal() {
        val activity = launch()
        assertTrue(TeleprompterScript.isHorizontal(activity))
        assertEquals(
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE,
            activity.requestedOrientation
        )
    }

    @Test
    fun theFormatCanBeSwitchedToVerticalAndBack() {
        val activity = launch()
        activity.applyFormat(false, save = true)
        assertFalse(TeleprompterScript.isHorizontal(activity))
        assertEquals(
            ActivityInfo.SCREEN_ORIENTATION_PORTRAIT,
            activity.requestedOrientation
        )
        activity.applyFormat(true, save = true)
        assertTrue(TeleprompterScript.isHorizontal(activity))
        assertEquals(
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE,
            activity.requestedOrientation
        )
    }

    @Test
    fun theScriptStaysReadableInAWideFrame() {
        val activity = launch()
        val root = activity.window.decorView
        val field = findEditText(root)
        assertNotNull("no script field", field)
        field!!.setText(script)
        val width = 2340 / 2
        val height = 1080 / 2
        root.measure(
            View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY)
        )
        root.layout(0, 0, width, height)

        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        root.draw(Canvas(bitmap))
        val out = File("build/reports/bidik-teleprompter-landscape.png").apply {
            parentFile?.mkdirs()
        }
        FileOutputStream(out).use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        assertTrue("render missing: $out", out.exists() && out.length() > 5_000)

        val overlay = findTextView(root, script)
        assertNotNull("the script is not drawn in a wide frame", overlay)
        val density = activity.resources.displayMetrics.density
        assertTrue(
            "script text must stay at least 20sp, was ${overlay!!.textSize / density}sp",
            overlay.textSize / density >= 20f
        )
        assertTrue("the text panel must start on screen", yOnScreen(root, overlay) >= 0)
        assertNotNull("Start recording missing in a wide frame", findButton(root, "Start recording"))
        assertNotNull("Back missing in a wide frame", findButton(root, "Back"))
        assertNotNull("the format toggle is missing", findButtonStartingWith(root, "Format:"))
    }

    private fun findEditText(view: View): EditText? {
        if (view is EditText) return view
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) findEditText(view.getChildAt(i))?.let { return it }
        }
        return null
    }

    private fun findTextView(view: View, text: String): TextView? {
        if (view is TextView && view !is EditText && view.text.toString() == text) return view
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                findTextView(view.getChildAt(i), text)?.let { return it }
            }
        }
        return null
    }

    private fun findButton(view: View, text: String): Button? {
        if (view is Button && view.visibility == View.VISIBLE &&
            view.text.toString() == text
        ) {
            return view
        }
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                findButton(view.getChildAt(i), text)?.let { return it }
            }
        }
        return null
    }

    private fun findButtonStartingWith(view: View, prefix: String): Button? {
        if (view is Button && view.visibility == View.VISIBLE &&
            view.text.toString().startsWith(prefix)
        ) {
            return view
        }
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                findButtonStartingWith(view.getChildAt(i), prefix)?.let { return it }
            }
        }
        return null
    }

    private fun yOnScreen(root: View, view: View): Int {
        var y = 0
        var current: View? = view
        while (current != null && current !== root) {
            y += current.top
            current = current.parent as? View
        }
        return y
    }
}
