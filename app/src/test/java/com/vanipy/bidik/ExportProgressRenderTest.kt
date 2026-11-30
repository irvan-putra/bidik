package com.vanipy.bidik

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.FileOutputStream

/**
 * Renders the export progress block with real Skia at phone width,
 * mid-export on a slow phone, for pixel inspection (same pattern as
 * the other render tests; CI uploads the PNGs).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ExportProgressRenderTest {

    private fun render(view: View, w: Int, name: String): File {
        view.measure(
            View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        )
        view.layout(0, 0, w, view.measuredHeight)
        val bmp = Bitmap.createBitmap(w, view.measuredHeight, Bitmap.Config.ARGB_8888)
        bmp.eraseColor(0xFF303030.toInt())
        view.draw(Canvas(bmp))
        val out = File("build/reports/$name").apply { parentFile?.mkdirs() }
        FileOutputStream(out).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        assertTrue("render missing: $out", out.exists() && out.length() > 1_000)
        return out
    }

    @Test
    fun rendersMidExportBlock() {
        val ctx = ApplicationProvider.getApplicationContext<android.app.Application>()
        ctx.setTheme(android.R.style.Theme_Material_Dialog_Alert)
        var now = 0L
        val p = ExportProgress("Re-encoding MP4") { now }
        p.plan(listOf("re-encoding video frames", "copying the sound", "writing the file"))
        p.advance()
        for (f in 1..96) { now = f * 480L; p.frames(f.toLong(), 228) }
        now += 200
        val panel = ExportProgressPanel(ctx)
        panel.start(p)
        render(panel, 1080 / 2, "bidik-export-progress-mid.png")
        val snap = p.snapshot()
        assertTrue(snap.text(), snap.text().contains("frame 96 of 228"))

        // Start of the export: nothing measurable yet.
        val fresh = ExportProgress("Building GIF") { now }
        val first = ExportProgressPanel(ctx)
        first.start(fresh)
        render(first, 1080 / 2, "bidik-export-progress-start.png")
    }
}
