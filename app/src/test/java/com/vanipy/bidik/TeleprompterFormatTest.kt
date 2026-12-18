package com.vanipy.bidik

import android.Manifest
import android.app.Application
import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.widget.FrameLayout
import android.view.SurfaceView
import android.graphics.Canvas
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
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
    fun theFieldAndTheOverlayNeverShowTogether() {
        val activity = launch()
        val root = activity.window.decorView
        val field = findEditText(root)
        assertNotNull(field)
        val overlay = findScroll(root)
        assertNotNull(overlay)
        // A blank script opens in editing mode: field shown, overlay hidden.
        assertEquals(View.VISIBLE, field!!.visibility)
        assertEquals(View.GONE, overlay!!.visibility)
        activity.setEditing(false)
        assertEquals(View.GONE, field.visibility)
        assertEquals(View.VISIBLE, overlay.visibility)
        activity.setEditing(true)
        assertEquals(View.VISIBLE, field.visibility)
        assertEquals(View.GONE, overlay.visibility)
    }

    @Test
    fun theControlsCanBeHiddenAndBroughtBackByTappingThePreview() {
        val activity = launch()
        val root = activity.window.decorView
        val hide = findButton(root, "Hide")
        assertNotNull("Hide button missing", hide)
        // The panel is the button row's parent: button -> row -> panel.
        val row = hide!!.parent as View
        val panel = row.parent as View
        hide.performClick()
        assertTrue("the controls must be hidden", activity.controlsAreHidden())
        assertEquals(
            "the panel must go away, found ${panel.javaClass.simpleName}",
            View.GONE, panel.visibility
        )
        // 0.1.22: a tap on the picture records, a hold brings the controls
        // back, so that a stray touch cannot start a clip.
        val preview = findSurfaceView(root)
        assertNotNull("no preview surface to hold", preview)
        preview!!.performLongClick()
        assertFalse("a hold brings the controls back", activity.controlsAreHidden())
        assertEquals(View.VISIBLE, panel.visibility)
    }

    @Test
    fun aTapOnThePictureWithTheControlsShowingDoesNothing() {
        val activity = launch()
        val preview = findSurfaceView(activity.window.decorView)
        assertNotNull(preview)
        preview!!.performClick()
        assertFalse("a stray touch must not start a clip", activity.countingNow())
    }

    @Test
    fun aTapOnThePictureWhileHiddenStartsAClip() {
        val activity = launch()
        val root = activity.window.decorView
        findButton(root, "Hide")!!.performClick()
        val preview = findSurfaceView(root)
        assertNotNull(preview)
        preview!!.performClick()
        assertTrue("a tap while hidden must start a clip", activity.countingNow())
    }

    @Test
    fun draggingTheScriptDoesNotStartAClip() {
        val activity = launch()
        val root = activity.window.decorView
        findButton(root, "Hide")!!.performClick()
        val overlay = findScroll(root)
        assertNotNull(overlay)
        val now = android.os.SystemClock.uptimeMillis()
        fun touch(action: Int, x: Float, y: Float) =
            android.view.MotionEvent.obtain(now, now, action, x, y, 0)
        overlay!!.dispatchTouchEvent(touch(android.view.MotionEvent.ACTION_DOWN, 100f, 100f))
        overlay.dispatchTouchEvent(touch(android.view.MotionEvent.ACTION_MOVE, 300f, 260f))
        overlay.dispatchTouchEvent(touch(android.view.MotionEvent.ACTION_UP, 300f, 260f))
        assertFalse("a drag must not start a clip", activity.countingNow())
    }

    @Test
    fun theScriptCanGoLowerOnceTheControlsAreHidden() {
        val activity = launch()
        activity.setEditing(false)
        val root = activity.window.decorView
        val overlay = findScroll(root)
        assertNotNull(overlay)
        dragDown(overlay!!)
        val shownTop = (overlay.layoutParams as FrameLayout.LayoutParams).topMargin
        findButton(root, "Hide")!!.performClick()
        dragDown(overlay)
        val hiddenTop = (overlay.layoutParams as FrameLayout.LayoutParams).topMargin
        assertTrue(
            "the block must reach lower with the controls hidden: shown=$shownTop hidden=$hiddenTop",
            hiddenTop > shownTop
        )
        val height = overlay.layoutParams.height
        val screenHeight = activity.resources.displayMetrics.heightPixels
        assertTrue("bottom off screen", hiddenTop + height <= screenHeight)
    }

    private fun dragDown(overlay: View) {
        val now = android.os.SystemClock.uptimeMillis()
        fun touch(action: Int, y: Float) =
            android.view.MotionEvent.obtain(now, now, action, 100f, y, 0)
        overlay.dispatchTouchEvent(touch(android.view.MotionEvent.ACTION_DOWN, 100f))
        overlay.dispatchTouchEvent(touch(android.view.MotionEvent.ACTION_MOVE, 4000f))
        overlay.dispatchTouchEvent(touch(android.view.MotionEvent.ACTION_UP, 4000f))
    }

    @Test
    fun theCountdownIsOnScreenAndClearOfTheScriptWithTheControlsHidden() {
        val activity = launch()
        activity.setEditing(false)
        val root = activity.window.decorView
        val overlay = findScroll(root)
        assertNotNull(overlay)
        // Put the script at the bottom of the picture first, which is the
        // position 0.1.23 lost the countdown from.
        findButton(root, "Hide")!!.performClick()
        dragDown(overlay!!)
        val preview = findSurfaceView(root)
        assertNotNull(preview)
        preview!!.performClick()
        assertTrue("the tap must start the countdown", activity.countingNow())

        val width = activity.resources.displayMetrics.widthPixels
        val height = activity.resources.displayMetrics.heightPixels
        root.measure(
            View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY)
        )
        root.layout(0, 0, width, height)

        val numeral = findTextView(root, "3")
        assertNotNull("the countdown numeral is missing", numeral)
        assertEquals("the numeral must be visible", View.VISIBLE, numeral!!.visibility)
        val top = yOnScreen(root, numeral)
        val bottom = top + numeral.height
        assertTrue(
            "the numeral must be fully on screen: top=$top bottom=$bottom screen=$height",
            top >= 0 && bottom <= height
        )
        assertTrue("the numeral has no height", numeral.height > 40)
        assertNotNull("the numeral needs its dark pill", numeral.background)
        // And near the left edge, where he looks at the lens.
        val left = xOnScreen(root, numeral)
        assertTrue("the numeral must sit near the left edge, was $left", left < width / 3)
    }

    private fun xOnScreen(root: View, target: View): Int {
        var x = 0
        var current: View? = target
        while (current != null && current !== root) {
            x += current.left
            current = current.parent as? View
        }
        return x
    }

    @Test
    fun theWidthButtonNarrowsTheScriptAndLeftSnapsItToTheEdge() {
        val activity = launch()
        activity.setEditing(false)
        val root = activity.window.decorView
        val overlay = findScroll(root)
        assertNotNull(overlay)
        val full = overlay!!.layoutParams.width
        activity.cycleWidth()
        val narrow = overlay.layoutParams.width
        assertTrue("full=$full narrow=$narrow", narrow < full)
        activity.snapToLeft()
        val margin = (overlay.layoutParams as FrameLayout.LayoutParams).leftMargin
        assertTrue("left margin must be the plain margin, was $margin", margin <= 40)
    }

    @Test
    fun theScriptStaysReadableInAWideFrame() {
        val activity = launch()
        val root = activity.window.decorView
        val field = findEditText(root)
        assertNotNull("no script field", field)
        field!!.setText(script)
        // 0.1.21: the field and the overlay never show together; the overlay
        // is what a recording sees, so that is what is rendered here.
        activity.setEditing(false)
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
        assertTrue(
            "the editing field must be hidden while the overlay shows",
            field.visibility != View.VISIBLE
        )
        val overlayBox = overlay!!.parent as View
        val overlayBottom = yOnScreen(root, overlayBox) + overlayBox.height
        val status = findTextStartingWith(root, "ready")
        assertNotNull("status line missing", status)
        val panelTop = yOnScreen(root, status!!)
        assertTrue(
            "the overlay ($overlayBottom) must stay clear of the controls ($panelTop)",
            overlayBottom <= panelTop
        )
        assertNotNull("Start recording missing in a wide frame", findButton(root, "Record"))
        assertNotNull("Back missing in a wide frame", findButton(root, "Back"))
        assertNotNull("the format toggle is missing", findButton(root, "16:9"))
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

    private fun findScroll(view: View): ScrollView? {
        if (view is ScrollView) return view
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) findScroll(view.getChildAt(i))?.let { return it }
        }
        return null
    }

    private fun findSurfaceView(view: View): SurfaceView? {
        if (view is SurfaceView) return view
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                findSurfaceView(view.getChildAt(i))?.let { return it }
            }
        }
        return null
    }

    /** The control panel: the only vertical group that holds the Hide button. */
    private fun findPanel(view: View): View? {
        if (view is ViewGroup && findButton(view, "Hide") != null &&
            view is LinearLayout && view.orientation == LinearLayout.VERTICAL
        ) {
            return view
        }
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) findPanel(view.getChildAt(i))?.let { return it }
        }
        return null
    }

    private fun findTextStartingWith(view: View, prefix: String): TextView? {
        if (view is TextView && view !is EditText &&
            view.text.toString().startsWith(prefix)
        ) {
            return view
        }
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                findTextStartingWith(view.getChildAt(i), prefix)?.let { return it }
            }
        }
        return null
    }

    private fun findButton(view: View, text: String): Button? {
        // The back control is a left arrow whose description says where it
        // goes, so a label match also reads the description.
        if (view is Button && view.visibility == View.VISIBLE &&
            (view.text.toString() == text || view.contentDescription?.toString() == text ||
                view.contentDescription?.toString()?.startsWith("$text ") == true)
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
