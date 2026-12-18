package com.vanipy.bidik

import android.Manifest
import android.app.Application
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowMediaPlayer
import java.io.File
import java.io.FileOutputStream

/**
 * The two recording screens with the level meter on them, at his phone's size.
 *
 * 1080x2340 at 420 dpi is 411x891 dp, the A24 he holds at arm's length. The
 * meter is given a reading directly - the host has no microphone - so what
 * this shows is the layout and the words, not a live level.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-420dpi")
class MeterScreensRenderTest {

    private fun app(): Application = ApplicationProvider.getApplicationContext()

    private fun render(activity: android.app.Activity, name: String): View {
        val root = activity.window.decorView
        val dm = activity.resources.displayMetrics
        root.measure(
            View.MeasureSpec.makeMeasureSpec(dm.widthPixels, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(dm.heightPixels, View.MeasureSpec.EXACTLY)
        )
        root.layout(0, 0, dm.widthPixels, dm.heightPixels)
        val bmp = Bitmap.createBitmap(dm.widthPixels, dm.heightPixels, Bitmap.Config.ARGB_8888)
        root.draw(Canvas(bmp))
        val out = File("build/reports/$name").apply { parentFile?.mkdirs() }
        FileOutputStream(out).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        assertTrue("render missing: $out", out.exists() && out.length() > 5_000)
        return root
    }

    @Test
    fun theDubScreenWithTheMeter() {
        val dir = RecordingStore.dir(app())
        dir.mkdirs()
        val mp4 = File(dir, "bidik-20261218-080000.mp4").apply { writeBytes(ByteArray(2048) { 1 }) }
        shadowOf(app()).grantPermissions(Manifest.permission.RECORD_AUDIO)
        ShadowMediaPlayer.addMediaInfo(
            org.robolectric.shadows.util.DataSource.toDataSource(mp4.absolutePath),
            ShadowMediaPlayer.MediaInfo(20_000, 0)
        )
        val intent = Intent(app(), DubActivity::class.java)
            .putExtra(DubActivity.EXTRA_SOURCE, mp4.name)
        val activity = Robolectric.buildActivity(DubActivity::class.java, intent).setup().get()
        shadowOf(android.os.Looper.getMainLooper()).idle()
        activity.showMeterForTest(8_000)
        shadowOf(android.os.Looper.getMainLooper()).idle()
        render(activity, "bidik-dub-meter.png")
        // The meter draws its own words, so the check reads the view rather
        // than hunting for a TextView that was never there.
        val meter = findMeter(activity.window.decorView)
        assertTrue("the meter must be on the dub screen", meter != null)
        assertEquals("a good level must read as good", "good", meter!!.labelText())
        mp4.delete()
    }

    @Test
    fun theCameraScreenWithTheMeter() {
        shadowOf(app()).grantPermissions(
            Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO
        )
        val activity = Robolectric.buildActivity(TeleprompterActivity::class.java).setup().get()
        activity.applyFormat(false, save = false)
        activity.showMeterForTest(8_000)
        shadowOf(android.os.Looper.getMainLooper()).idle()
        render(activity, "bidik-camera-meter.png")
        assertTrue(
            "the check must say what it is",
            activity.meterNoteForTest().startsWith("what the microphone hears now")
        )
        val meter = findMeter(activity.window.decorView)
        assertTrue("the meter must be on the camera screen", meter != null)
        assertEquals("a good level must read as good", "good", meter!!.labelText())

        // Every label needs visible space on both sides of its own cell. The
        // first render of this row had "Test mic" flush against the left
        // edge, which no assertion here would have caught before.
        val density = activity.resources.displayMetrics.density
        val row = findRowHolding(activity.window.decorView, "Test mic")
        assertTrue("the options row must be on the camera screen", row != null)
        var tightest = 999f
        var tightestLabel = ""
        for (i in 0 until row!!.childCount) {
            val cell = row.getChildAt(i) as? android.widget.TextView ?: continue
            if (!cell.isShown) continue
            val paint = android.graphics.Paint(cell.paint)
            paint.textSize = cell.textSize
            val textDp = paint.measureText(cell.text.toString()) / density
            val gap = (cell.width / density - textDp) / 2f
            println("  '${cell.text}': cell ${cell.width / density} dp, " +
                "text ${"%.1f".format(textDp)} dp, side gap ${"%.1f".format(gap)} dp, " +
                "text size ${"%.1f".format(cell.textSize / density)} sp")
            if (gap < tightest) {
                tightest = gap
                tightestLabel = cell.text.toString()
            }
        }
        assertTrue(
            "every label needs at least 3 dp of visible space each side; " +
                "the tightest is '$tightestLabel' at ${"%.1f".format(tightest)} dp",
            tightest >= 3f
        )
    }

    private fun findRowHolding(v: View, label: String): ViewGroup? {
        if (v is android.widget.TextView && v.text.toString() == label) {
            return v.parent as? ViewGroup
        }
        if (v is ViewGroup) {
            for (i in 0 until v.childCount) {
                val found = findRowHolding(v.getChildAt(i), label)
                if (found != null) return found
            }
        }
        return null
    }

    private fun findMeter(v: View): LevelMeterView? {
        if (v is LevelMeterView) return v
        if (v is ViewGroup) {
            for (i in 0 until v.childCount) {
                val found = findMeter(v.getChildAt(i))
                if (found != null) return found
            }
        }
        return null
    }

    private fun findTextStarting(v: View, prefix: String): Boolean {
        if (v is android.widget.TextView && v.text.toString().startsWith(prefix)) return true
        if (v is ViewGroup) {
            for (i in 0 until v.childCount) {
                if (findTextStarting(v.getChildAt(i), prefix)) return true
            }
        }
        return false
    }
}
