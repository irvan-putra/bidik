package com.vanipy.bidik

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.FileOutputStream

/**
 * Renders MainActivity with real Skia (Robolectric native graphics) at
 * phone-width portrait and writes a PNG for pixel inspection - the same
 * no-device verification pattern as tindak's render-check. CI uploads the
 * PNG as a run artifact.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MainActivityRenderTest {

    @Test
    fun rendersMainScreenAtPhoneWidth() {
        // One saved recording so the render also shows the list rows.
        val app = ApplicationProvider.getApplicationContext<android.app.Application>()
        val dir = RecordingStore.dir(app)
        dir.mkdirs()
        val mp4 = File(dir, "bidik-20261119-090000.mp4")
        mp4.writeBytes(ByteArray(1024) { it.toByte() })
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val activity = controller.get()
        Thread.sleep(1500)
        val root = activity.window.decorView
        val w = 1080 / 2 // 360dp at 2x density, typical phone width
        val h = 2400 / 2
        root.measure(
            View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY)
        )
        root.layout(0, 0, w, h)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        root.draw(Canvas(bmp))
        val out = File("build/reports/bidik-main-activity.png").apply { parentFile?.mkdirs() }
        FileOutputStream(out).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        assertTrue("render missing: $out", out.exists() && out.length() > 5_000)

        assertTrue("Record screen button must be present", findButton(root, "Record screen"))
        assertTrue("Diagnostics button must be on the main screen", findButton(root, "Diagnostics"))
        assertTrue("the page-capture Run button must be gone", !findButton(root, "Run capture"))
        assertTrue("the old Menu button must be gone", !findButton(root, "Menu"))

        // Options: sliders show the chosen value in their label;
        // on/off options carry full-width labels that cannot
        // truncate ("Motion" must never render as "Motio").
        // The value lives in its own field on the slider's line now, so the
        // label names the option and the field carries the number.
        assertTrue("Start delay label missing", findText(root, "Start delay"))
        assertTrue("Auto-stop label missing", findText(root, "Auto-stop"))
        assertTrue("Start delay value missing", findText(root, "3"))
        assertTrue("Auto-stop value missing", findText(root, "0"))
        assertTrue("Start delay slider missing", findSeekBar(root))
        assertTrue("no leftover segment buttons", !findButton(root, "3s") && !findButton(root, "3S"))
        assertTrue(findText(root, "Hide system bars"))
        assertTrue(findText(root, "Microphone"))
        assertTrue(findText(root, "Motion log (CSV sidecar)"))
        assertTrue(findText(root, "Motion dot in the video"))
        assertTrue(findText(root, "Handycam shake"))

        // The recording name sits on its own full-width line.
        assertTrue(
            "recording name must render on its own line",
            findText(root, "bidik-20261119-090000.mp4  1 KB")
        )
        mp4.delete()
    }

    @Test
    fun recordingRowsShowGifAndShareActions() {
        // A saved MP4 must offer the end-user trim export and share
        // actions directly on its row.
        val app = ApplicationProvider.getApplicationContext<android.app.Application>()
        val dir = RecordingStore.dir(app)
        dir.mkdirs()
        val mp4 = File(dir, "bidik-20261119-090000.mp4")
        mp4.writeBytes(ByteArray(1024) { it.toByte() })
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val activity = controller.get()
        Thread.sleep(1500)
        val root = activity.window.decorView
        assertTrue("Trim action missing on a saved mp4 row", findButton(root, "Trim"))
        assertTrue("Share action missing on a saved mp4 row", findButton(root, "Share"))
        assertTrue("View action missing on a saved mp4 row", findButton(root, "View"))
        assertTrue("Delete action missing on a saved mp4 row", findButton(root, "Delete"))
        mp4.delete()
    }

    @Test
    fun deleteAsksFirstAndOnlyThenRemovesTheFile() {
        val app = ApplicationProvider.getApplicationContext<android.app.Application>()
        val dir = RecordingStore.dir(app)
        dir.mkdirs()
        val mp4 = File(dir, "bidik-20261119-091500.mp4")
        mp4.writeBytes(ByteArray(1024) { it.toByte() })
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val activity = controller.get()
        Thread.sleep(1500)
        assertTrue("Delete action missing", clickButton(activity.window.decorView, "Delete"))
        val dialog = org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog()
        assertTrue("delete must ask for confirmation first", dialog != null)
        assertTrue("file must survive opening the dialog", mp4.exists())
        dialog!!.getButton(android.app.AlertDialog.BUTTON_POSITIVE).performClick()
        // AlertDialog dispatches button clicks through a Handler message;
        // under Robolectric's paused looper the delete has not run until
        // the main looper is idled.
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
        assertTrue("confirmed delete must remove the file", !mp4.exists())
        mp4.delete()
    }

    companion object {
        fun clickButton(v: View, label: String): Boolean {
            if (v is android.widget.Button && v.text.toString() == label) {
                v.performClick()
                return true
            }
            if (v is android.view.ViewGroup) {
                for (i in 0 until v.childCount) {
                    if (clickButton(v.getChildAt(i), label)) return true
                }
            }
            return false
        }

        fun findText(v: View, label: String): Boolean {
            if (v is android.widget.TextView && v.text.toString() == label) return true
            if (v is android.view.ViewGroup) {
                for (i in 0 until v.childCount) {
                    if (findText(v.getChildAt(i), label)) return true
                }
            }
            return false
        }

        fun findSeekBar(v: View): Boolean {
            if (v is android.widget.SeekBar) return true
            if (v is android.view.ViewGroup) {
                for (i in 0 until v.childCount) {
                    if (findSeekBar(v.getChildAt(i))) return true
                }
            }
            return false
        }

        fun findButton(v: View, label: String): Boolean {
            if (v is android.widget.Button && v.text.toString() == label) return true
            if (v is android.view.ViewGroup) {
                for (i in 0 until v.childCount) {
                    if (findButton(v.getChildAt(i), label)) return true
                }
            }
            return false
        }
    }}
