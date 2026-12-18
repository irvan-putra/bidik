package com.vanipy.bidik

import android.Manifest
import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RuntimeEnvironment
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowAlertDialog
import java.io.File
import java.io.FileOutputStream

/**
 * The camera screen's three button groups at his phone's size, drawn and
 * measured: the toggle strip, the bottom row, and the Clip length dialog's
 * presets.
 *
 * His complaint, with two screenshots: "these buttons look ugly as tall
 * ones", then "also ugly here". The labels wrap - TEST MIC as TE/ST/MI/C,
 * W40 as W4/0, and in the dialog 10S as a column of 1/0/S - so each row's
 * height is set by the worst-wrapped label rather than by the buttons.
 *
 * His phone is a Galaxy A24: 1080x2340 at 420 dpi, 411x891 dp, and the
 * wrapping appears in the vertical format, which is the shape his
 * screenshots came from. This writes a PNG per group and prints each
 * button's measured size in dp, its line count, the width its label needs,
 * and the largest text size that would keep it on one line.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-420dpi")
class TeleprompterOptionsRowRenderTest {

    /** His phone's text is larger than the default this host uses. */
    private val hisFontScale = 1.3f

    @After
    fun resetFontScale() {
        RuntimeEnvironment.setFontScale(1f)
    }

    private fun launch(): TeleprompterActivity {
        val app = ApplicationProvider.getApplicationContext<Application>()
        shadowOf(app).grantPermissions(
            Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO
        )
        val activity = Robolectric.buildActivity(TeleprompterActivity::class.java).setup().get()
        activity.applyFormat(false, save = false)
        return activity
    }

    @Test
    fun theButtonGroupsAtHisPhoneWidth() {
        // The same size and text scale as his phone, so a row that wraps on
        // the A24 wraps here.
        RuntimeEnvironment.setFontScale(hisFontScale)
        val activity = launch()
        val root = activity.window.decorView
        val dm = activity.resources.displayMetrics
        val w = dm.widthPixels
        val h = dm.heightPixels
        root.measure(
            View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY)
        )
        root.layout(0, 0, w, h)

        val screen = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        root.draw(Canvas(screen))
        save(screen, "build/reports/bidik-camera-portrait.png")

        val testMic = findButton(root, "Test mic")
        assertNotNull("the toggle strip must be on this screen", testMic)
        val toggleRow = testMic!!.parent as ViewGroup
        println("== toggle strip: ${toggleRow.width / dm.density} dp wide, " +
            "${toggleRow.height / dm.density} dp tall")
        measureChildren(toggleRow, dm.density)
        saveRow(toggleRow, "build/reports/bidik-camera-toggle-row.png")

        // The back control in this row is a left arrow, not the word, so the
        // row is found by Record and the arrow is checked where it belongs.
        val record = findButton(root, "Record")
        assertNotNull("the bottom row must be on this screen", record)
        val bottomRow = record!!.parent as ViewGroup
        val labels = (0 until bottomRow.childCount).mapNotNull { i ->
            val child = bottomRow.getChildAt(i)
            if (child is TextView && child.visibility == View.VISIBLE) {
                child.text.toString()
            } else {
                null
            }
        }
        println("== bottom row order: ${labels.joinToString(" | ")}")
        assertTrue(
            "the back control must be the far-left button, was ${labels.firstOrNull()}",
            labels.firstOrNull() == "\u2190"
        )
        assertTrue(
            "the row must read arrow, Record, Clip, Hide, was ${labels.joinToString(" | ")}",
            labels.size == 4 && labels[1] == "Record" &&
                labels[2].startsWith("Clip ") && labels[3] == "Hide"
        )
        assertTrue(
            "the arrow must still say where it goes, for a screen reader",
            bottomRow.getChildAt(0).contentDescription?.toString() == "Back to the clips"
        )
        println("== bottom row: ${bottomRow.width / dm.density} dp wide, " +
            "${bottomRow.height / dm.density} dp tall")
        measureChildren(bottomRow, dm.density)
        saveRow(bottomRow, "build/reports/bidik-camera-bottom-row.png")

        activity.showClipLengthDialog()
        val dialog = ShadowAlertDialog.getLatestAlertDialog()
        assertNotNull("the clip length dialog must open", dialog)
        val dialogRoot = dialog!!.window!!.decorView
        dialogRoot.measure(
            View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.AT_MOST)
        )
        dialogRoot.layout(0, 0, dialogRoot.measuredWidth, dialogRoot.measuredHeight)
        val presets = findRowHolding(dialogRoot, "10S") ?: findRowHolding(dialogRoot, "10s")
        assertNotNull("the preset row must be in the dialog", presets)
        println("== dialog presets: ${presets!!.width / dm.density} dp wide, " +
            "${presets.height / dm.density} dp tall")
        measureChildren(presets, dm.density)
        val dialogBmp = Bitmap.createBitmap(
            dialogRoot.measuredWidth, dialogRoot.measuredHeight, Bitmap.Config.ARGB_8888
        )
        dialogRoot.draw(Canvas(dialogBmp))
        save(dialogBmp, "build/reports/bidik-camera-clip-dialog.png")
    }

    private fun measureChildren(row: ViewGroup, density: Float) {
        for (i in 0 until row.childCount) {
            val child = row.getChildAt(i)
            if (child is TextView) measure(child, density)
        }
    }

    private fun measure(button: TextView, density: Float) {
        val label = button.text.toString()
        val wDp = button.width / density
        val hDp = button.height / density
        val padL = button.paddingLeft / density
        val padR = button.paddingRight / density
        val padT = button.paddingTop / density
        val padB = button.paddingBottom / density
        val sizeSp = button.textSize / density
        val available = (button.width - button.paddingLeft - button.paddingRight) / density

        val paint = Paint(button.paint)
        paint.textSize = button.textSize
        val neededDp = paint.measureText(label) / density

        var fitted = 0f
        var s = sizeSp
        while (s >= 5f) {
            paint.textSize = s * density
            if (paint.measureText(label) / density <= available) {
                fitted = s
                break
            }
            s -= 0.5f
        }
        val fm = paint.fontMetrics
        val oneLineDp = (fm.descent - fm.ascent) / density + padT + padB

        // The .format must see the whole format string: applied to the second
        // half alone it read "'Test mic'" as a float and threw.
        val line = ("  %-9s %5.1f x %5.1f dp  lines=%d  text %.1f sp (needs %.1f, has %.1f dp)" +
            "  fits one line at %.1f sp = %.1f dp tall  shown=%s").format(
            "'$label'", wDp, hDp, button.lineCount, sizeSp, neededDp, available,
            fitted, oneLineDp, if (button.isShown) "yes" else "no"
        )
        println(line)
    }

    private fun saveRow(row: View, path: String) {
        val bmp = Bitmap.createBitmap(row.width, row.height, Bitmap.Config.ARGB_8888)
        row.draw(Canvas(bmp))
        save(bmp, path)
    }

    private fun save(bmp: Bitmap, path: String): File {
        val out = File(path).apply { parentFile?.mkdirs() }
        FileOutputStream(out).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        assertTrue("render missing: $out", out.exists() && out.length() > 2_000)
        return out
    }

    private fun findButton(v: View, label: String): Button? {
        if (v is Button && v.text.toString() == label) return v
        if (v is ViewGroup) {
            for (i in 0 until v.childCount) {
                val found = findButton(v.getChildAt(i), label)
                if (found != null) return found
            }
        }
        return null
    }

    private fun findRowHolding(v: View, label: String): ViewGroup? {
        val button = findButton(v, label) ?: return null
        return button.parent as? ViewGroup
    }
}
