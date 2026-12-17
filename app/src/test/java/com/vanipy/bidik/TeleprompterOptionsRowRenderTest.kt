package com.vanipy.bidik

import android.Manifest
import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.FileOutputStream

/**
 * The camera screen's control row at his phone's size, drawn and measured.
 *
 * His complaint, with a screenshot: "these buttons look ugly as tall ones".
 * The screenshot shows Test mic wrapping to TE/ST/MI/C, Script to SC/RIP/T,
 * W40 to W4/0, Left to LEF/T and 9:16 to 9:1/6, so the row's height is set
 * by the worst-wrapped label rather than by the buttons.
 *
 * His phone is a Galaxy A24: 1080x2340 at 420 dpi, 411x891 dp. This renders
 * the screen in the vertical format, which is where the row is 411 dp wide
 * and the wrapping appears, and writes both the whole screen and the row on
 * its own as PNGs.
 *
 * It also prints, for every control in the row: its measured size in dp, how
 * many lines its label takes, the width the label needs at the current text
 * size, and the largest text size at which the label would sit on one line
 * inside the same cell. That last number is what a single-line fix costs.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-420dpi")
class TeleprompterOptionsRowRenderTest {

    private fun launch(): TeleprompterActivity {
        val app = ApplicationProvider.getApplicationContext<Application>()
        shadowOf(app).grantPermissions(
            Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO
        )
        val activity = Robolectric.buildActivity(TeleprompterActivity::class.java).setup().get()
        // Vertical is the format where the row is 411 dp wide: the shape his
        // screenshot came from.
        activity.applyFormat(false, save = false)
        return activity
    }

    @Test
    fun theOptionsRowAtHisPhoneWidth() {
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

        val testMic = findButton(root, "Test mic")
        assertNotNull("the options row must be on this screen", testMic)
        val row = testMic!!.parent as ViewGroup

        val screen = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        root.draw(Canvas(screen))
        save(screen, "build/reports/bidik-teleprompter-portrait.png")

        val rowBmp = Bitmap.createBitmap(row.width, row.height, Bitmap.Config.ARGB_8888)
        row.draw(Canvas(rowBmp))
        val rowFile = save(rowBmp, "build/reports/bidik-teleprompter-options-row.png")

        println("== screen ${w}x${h} px, density ${dm.density} (${dm.densityDpi} dpi)")
        println("== row ${row.width / dm.density} x ${row.height / dm.density} dp, ${row.childCount} cells")
        for (i in 0 until row.childCount) {
            measure(row.getChildAt(i) as TextView, dm.density)
        }
        assertTrue("row render missing: $rowFile", rowFile.exists() && rowFile.length() > 2_000)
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

        // The largest text size at which this label sits on one line inside
        // the space the cell actually has for text.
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

        println(
            "  %-10s %5.1f x %5.1f dp  lines=%d  text %.1f sp (needs %.1f dp, has %.1f dp)" +
                "  single line at %.1f sp, %.1f dp tall  shown=%s".format(
                    "'$label'", wDp, hDp, button.lineCount, sizeSp, neededDp, available,
                    fitted, oneLineDp, if (button.isShown) "yes" else "no"
                )
        )
    }

    private fun save(bmp: Bitmap, path: String): File {
        val out = File(path).apply { parentFile?.mkdirs() }
        FileOutputStream(out).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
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
}
