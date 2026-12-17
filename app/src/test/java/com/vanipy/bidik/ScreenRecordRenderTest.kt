package com.vanipy.bidik

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.CompoundButton
import android.widget.TextView
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.FileOutputStream

/**
 * The screen recording screen at his phone's size, drawn with real Skia and
 * written as a PNG for pixel inspection, the same no-device pattern as the
 * other render tests.
 *
 * His phone is a Galaxy A24: 1080x2340 at 420 dpi, which is 411x891 dp. The
 * point of rendering at that size rather than at a generic one is that a
 * control that is too tall is only visible against the space it really has.
 *
 * The test also prints the measured height of every button, switch and the
 * header title in dp, so a report about "tall buttons" can name numbers
 * instead of opinions.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-420dpi")
class ScreenRecordRenderTest {

    @Test
    fun rendersTheScreenRecordingScreenAtHisPhoneSize() {
        val activity = Robolectric.buildActivity(ScreenRecordActivity::class.java).setup().get()
        val root = activity.window.decorView
        val dm = activity.resources.displayMetrics
        val w = dm.widthPixels
        val h = dm.heightPixels
        root.measure(
            View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY)
        )
        root.layout(0, 0, w, h)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        root.draw(Canvas(bmp))
        val out = File("build/reports/bidik-screen-recording.png").apply { parentFile?.mkdirs() }
        FileOutputStream(out).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }

        println("render ${w}x${h} px at density ${dm.density} (${dm.densityDpi} dpi)")
        report(root, dm.density)

        assertTrue("render missing: $out", out.exists() && out.length() > 5_000)
    }

    private fun report(v: View, density: Float, depth: Int = 0) {
        val label = when (v) {
            is Button -> "Button '${v.text}'"
            is CompoundButton -> "Switch '${(v as? TextView)?.text}'"
            is TextView -> if (v.text.isNullOrEmpty()) null else "Text '${v.text}'"
            else -> null
        }
        if (label != null) {
            val wDp = v.width / density
            val hDp = v.height / density
            val padT = v.paddingTop / density
            val padB = v.paddingBottom / density
            val minH = v.minimumHeight / density
            val lp = v.layoutParams
            val weight = (lp as? android.widget.LinearLayout.LayoutParams)?.weight ?: 0f
            val textSize = (v as? TextView)?.textSize?.let { it / density } ?: 0f
            // The format string has to be whole before .format sees it: on the
            // second literal alone it read a String as a number and threw.
            val line = ("%s%s: %.0f x %.0f dp, padding top/bottom %.0f/%.0f dp, " +
                "minimumHeight %.0f dp, text %.1f sp, weight %.1f, shown %s").format(
                "  ".repeat(depth), label, wDp, hDp, padT, padB, minH, textSize, weight,
                if (v.isShown) "yes" else "no"
            )
            println(line)
        }
        if (v is ViewGroup) {
            for (i in 0 until v.childCount) report(v.getChildAt(i), density, depth + 1)
        }
    }
}
