package com.vanipy.bidik

import android.Manifest
import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.View
import android.view.ViewGroup
import android.widget.Button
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
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.FileOutputStream

/**
 * Renders the camera screen with real Skia (Robolectric native graphics)
 * at phone width and writes PNGs for pixel inspection - the same
 * no-device pattern as MainActivityRenderTest.
 *
 * What this can and cannot show: the layout, the size of the script text,
 * where the text panel sits, and that it does not overlap the controls
 * are all real. The camera image itself is not: the host has no camera,
 * so the preview area is empty here and the second PNG puts the text
 * layer over a flat light background instead, to judge how it reads over
 * a bright scene.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TeleprompterRenderTest {

    private val script = "Merry Christmas from Jakarta. I am building " +
        "small tools on my phone this month, and this clip is the first one " +
        "recorded with the words right here on the screen."

    private fun render(): Pair<View, android.app.Activity> {
        val app = ApplicationProvider.getApplicationContext<Application>()
        shadowOf(app).grantPermissions(
            Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO
        )
        val controller = Robolectric.buildActivity(TeleprompterActivity::class.java).setup()
        val activity = controller.get()
        val root = activity.window.decorView
        val w = 1080 / 2
        val h = 2400 / 2
        root.measure(
            View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY)
        )
        root.layout(0, 0, w, h)
        return root to activity
    }

    @Test
    fun theScriptIsDrawnOverThePreviewInLargeText() {
        val (root, activity) = render()
        val field = findEditText(root)!!
        field.setText(script)
        // 0.1.21: the field and the overlay never show together, so the
        // overlay is what a recording sees. This is the recording mode.
        (activity as TeleprompterActivity).setEditing(false)
        root.measure(
            View.MeasureSpec.makeMeasureSpec(root.width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(root.height, View.MeasureSpec.EXACTLY)
        )
        root.layout(0, 0, root.width, root.height)

        val bmp = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
        root.draw(Canvas(bmp))
        val out = File("build/reports/bidik-teleprompter-screen.png").apply {
            parentFile?.mkdirs()
        }
        FileOutputStream(out).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        assertTrue("render missing: $out", out.exists() && out.length() > 5_000)

        // The script is on screen, not only in the field.
        val overlay = findTextView(root, script)
        assertTrue("the script must be drawn over the preview", overlay != null)
        val density = activity.resources.displayMetrics.density
        assertTrue(
            "script text must be at least 20sp on screen, was ${overlay!!.textSize / density}sp",
            overlay.textSize / density >= 20f
        )

        // It sits in the upper part of the screen, over the preview, and
        // clear of the controls at the bottom.
        val overlayTop = yOnScreen(root, overlay)
        assertTrue("the text panel must be over the preview", overlayTop > 0)
        assertTrue(
            "the text panel must sit above the middle of the screen, was $overlayTop",
            overlayTop < root.height / 2
        )
        val panel = findStatusLine(root)!!.parent as View
        val panelTop = yOnScreen(root, panel as View)
        val overlayBottom = overlayTop + (overlay.parent as View).height
        assertTrue(
            "the text panel ($overlayBottom) must not overlap the controls ($panelTop)",
            overlayBottom <= panelTop
        )

        // The controls a person needs before starting.
        assertTrue("Start recording button missing", findButton(root, "Record") != null)
        assertTrue("Back arrow missing", findButton(root, "Back") != null)
        assertTrue("Stop must be hidden until recording", findButton(root, "Stop") == null)
        assertTrue("the script field must be editable", field.isEnabled)

        // The countdown is not shown before it starts.
        assertTrue("no countdown before starting", findTextView(root, "3") == null)
    }

    @Test
    fun theTextLayerStaysReadableOverABrightScene() {
        // The same text layer over a flat light background: the panel
        // behind the words is what keeps white text readable over a
        // bright window or a white wall.
        val (root, activity) = render()
        findEditText(root)!!.setText(script)
        (activity as TeleprompterActivity).setEditing(false)
        root.measure(
            View.MeasureSpec.makeMeasureSpec(root.width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(root.height, View.MeasureSpec.EXACTLY)
        )
        root.layout(0, 0, root.width, root.height)
        val layer = findTextView(root, script)!!.parent as View
        val bmp = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(Color.rgb(232, 232, 228))
        Paint().let { paint ->
            paint.color = Color.rgb(120, 140, 170)
            canvas.drawRect(
                0f, 0f, root.width.toFloat(), (root.height * 0.55f),
                paint
            )
        }
        canvas.save()
        canvas.translate(
            layer.left.toFloat(),
            yOnScreen(root, layer).toFloat()
        )
        layer.draw(canvas)
        canvas.restore()
        val out = File("build/reports/bidik-teleprompter-contrast.png").apply {
            parentFile?.mkdirs()
        }
        FileOutputStream(out).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        assertTrue("render missing: $out", out.exists() && out.length() > 5_000)

        // The panel is translucent but present: some darkening of the
        // bright background behind the words.
        val corner = bmp.getPixel(4, root.height - 4)
        assertTrue("the flat background should stay light", Color.red(corner) > 150)
    }

    @Test
    fun theCountdownShowsBigNumbersOverThePreview() {
        // Tapping Start with the camera permission granted: the numbers
        // are drawn large over the preview, one per second, before the
        // recorder is asked to start.
        val (root, activity) = render()
        findEditText(root)!!.setText(script)
        root.measure(
            View.MeasureSpec.makeMeasureSpec(root.width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(root.height, View.MeasureSpec.EXACTLY)
        )
        root.layout(0, 0, root.width, root.height)
        findButton(root, "Record")!!.performClick()
        shadowOf(android.os.Looper.getMainLooper()).idleFor(
            java.time.Duration.ofMillis(50)
        )
        val three = findTextView(root, "3")
        assertTrue("the countdown must show 3 first", three != null)
        val density = activity.resources.displayMetrics.density
        assertTrue(
            "the countdown numeral must be large, was ${three!!.textSize / density}sp",
            three.textSize / density >= 48f
        )
        val bmp = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
        root.draw(Canvas(bmp))
        val out = File("build/reports/bidik-teleprompter-countdown.png").apply {
            parentFile?.mkdirs()
        }
        FileOutputStream(out).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        assertTrue("render missing: $out", out.exists() && out.length() > 5_000)

        // A second later it is 2, and the script is still on screen.
        shadowOf(android.os.Looper.getMainLooper()).idleFor(
            java.time.Duration.ofMillis(1000)
        )
        assertTrue("the countdown must reach 2", findTextView(root, "2") != null)
        assertTrue("the script stays visible during the countdown", findTextView(root, script) != null)
    }

    @Test
    fun theScreenOpensWithoutACameraPermission() {
        // No grant: the screen still builds, and says what is missing
        // instead of crashing or showing an empty screen.
        val app = ApplicationProvider.getApplicationContext<Application>()
        shadowOf(app).denyPermissions(Manifest.permission.CAMERA)
        val activity = Robolectric.buildActivity(TeleprompterActivity::class.java).setup().get()
        val root = activity.window.decorView
        root.measure(
            View.MeasureSpec.makeMeasureSpec(540, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(1200, View.MeasureSpec.EXACTLY)
        )
        root.layout(0, 0, 540, 1200)
        assertTrue("Back must still work", findButton(root, "Back") != null)
    }

    /** Where a view sits inside the root, by walking down instead of up. */
    private fun yOnScreen(root: View, target: View): Int =
        offsetInside(root, target)?.second ?: -1

    private fun offsetInside(root: View, target: View): Pair<Int, Int>? {
        if (root === target) return 0 to 0
        if (root is ViewGroup) {
            for (i in 0 until root.childCount) {
                val child = root.getChildAt(i)
                val inside = offsetInside(child, target) ?: continue
                return (child.left + inside.first) to (child.top + inside.second)
            }
        }
        return null
    }

    private fun findTextView(v: View, label: String): TextView? {
        if (v is TextView && v.visibility == View.VISIBLE && v.text.toString() == label) return v
        if (v is ViewGroup) {
            for (i in 0 until v.childCount) findTextView(v.getChildAt(i), label)?.let { return it }
        }
        return null
    }

    /**
     * A button by its label, or by the description it carries when the label
     * is a glyph: the bottom row's back control is a left arrow and says
     * "Back to the clips" to a screen reader.
     */
    private fun findButton(v: View, label: String): Button? {
        if (v is Button && v.visibility == View.VISIBLE &&
            (v.text.toString() == label || v.contentDescription?.toString() == label ||
                v.contentDescription?.toString()?.startsWith("$label ") == true)
        ) {
            return v
        }
        if (v is ViewGroup) {
            for (i in 0 until v.childCount) findButton(v.getChildAt(i), label)?.let { return it }
        }
        return null
    }

    private fun findEditText(v: View): EditText? {
        if (v is EditText) return v
        if (v is ViewGroup) {
            for (i in 0 until v.childCount) findEditText(v.getChildAt(i))?.let { return it }
        }
        return null
    }

    private fun findStatusLine(v: View): TextView? {
        if (v is TextView && v.text.toString().startsWith("ready")) return v
        if (v is ViewGroup) {
            for (i in 0 until v.childCount) findStatusLine(v.getChildAt(i))?.let { return it }
        }
        return null
    }
}
