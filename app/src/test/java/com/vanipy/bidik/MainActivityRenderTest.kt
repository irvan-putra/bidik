package com.vanipy.bidik

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.widget.Button
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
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

        // The home screen is the clips, with one button per recorder. The
        // screen recording settings live on their own screen now, so none of
        // them may appear here.
        assertTrue("the camera recorder must be present", findButton(root, "Camera"))
        assertTrue("the screen recorder must be present", findButton(root, "Screen recording"))
        assertTrue("Diagnostics button must be on the main screen", findButton(root, "Diagnostics"))
        assertTrue("the page-capture Run button must be gone", !findButton(root, "Run capture"))
        assertTrue("the record button must not be on the home screen", !findButton(root, "Record screen"))
        // The panel itself is the thing to check: no Record button and no
        // "Screen recording" section header on the home screen. The recorder
        // button carries that name now, so the phrase may appear once, and
        // only as a button.
        val screenRecording = findAllText(root, "Screen recording")
        assertEquals(
            "'Screen recording' may only be the recorder button, found ${screenRecording.size}",
            1, screenRecording.size
        )
        assertTrue(
            "and that one must be a button",
            screenRecording.single() is Button
        )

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

        fun findAllText(v: View, label: String): MutableList<View> {
            val found = mutableListOf<View>()
            fun walk(view: View) {
                if (view is android.widget.TextView && view.text.toString() == label) found.add(view)
                if (view is android.view.ViewGroup) {
                    for (i in 0 until view.childCount) walk(view.getChildAt(i))
                }
            }
            walk(v)
            return found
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
