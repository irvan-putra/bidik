package com.vanipy.bidik

import android.Manifest
import android.app.Application
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.SurfaceView
import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowMediaPlayer
import java.io.File
import java.io.FileOutputStream

/**
 * The dub screen's picture and clock, which is what he could not use in
 * 0.1.27: a black rectangle with the timer stuck at 0:00.
 *
 * Two separate faults, so two separate checks: the picture has to be
 * drawn inside the view hierarchy (a TextureView, not a surface layer
 * behind the window), and the clock has to read the player while it
 * plays instead of being written once when the file opens.
 *
 * The third check is the script: the dub screen must show the same saved
 * script the camera screen uses, with the same controls.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DubScreenTest {

    private fun app(): Application = ApplicationProvider.getApplicationContext()

    private fun open(name: String, script: String? = null): DubActivity {
        val dir = RecordingStore.dir(app())
        dir.mkdirs()
        val mp4 = File(dir, name).apply { writeBytes(ByteArray(2_048) { it.toByte() }) }
        if (script != null) TeleprompterScript.set(app(), script)
        shadowOf(app()).grantPermissions(Manifest.permission.RECORD_AUDIO)
        ShadowMediaPlayer.addMediaInfo(
            org.robolectric.shadows.util.DataSource.toDataSource(mp4.absolutePath),
            ShadowMediaPlayer.MediaInfo(20_000, 0)
        )
        val intent = Intent(app(), DubActivity::class.java)
            .putExtra(DubActivity.EXTRA_SOURCE, mp4.name)
        val activity = Robolectric.buildActivity(DubActivity::class.java, intent).setup().get()
        shadowOf(android.os.Looper.getMainLooper()).idle()
        return activity
    }

    @Test
    fun thePictureIsDrawnInTheViewHierarchy() {
        val activity = open("bidik-20261215-150000.mp4")
        val root = activity.window.decorView
        assertTrue(
            "the picture must be a TextureView, which draws inside the window",
            findTextureView(root) != null
        )
        assertFalse(
            "a SurfaceView is a separate layer behind the window - the 0.1.27 black rectangle",
            findSurfaceView(root) != null
        )
    }

    @Test
    fun theClockFollowsThePlayerInsteadOfBeingWrittenOnce() {
        val activity = open("bidik-20261215-150100.mp4")
        assertTrue("the clock must keep ticking", activity.isTicking)
        activity.positionSource = { 7_000L }
        activity.tickForTest()
        assertEquals("0:07 / 0:20", activity.timeLabelForTest())
        activity.positionSource = { 19_500L }
        activity.tickForTest()
        assertEquals("0:19 / 0:20", activity.timeLabelForTest())
    }

    @Test
    fun theDubScreenReadsTheSameScriptAsTheCamera() {
        val script = "Merry Christmas from Jakarta. This is the line I read " +
            "while dubbing, and it keeps going so the panel has something to scroll."
        val activity = open("bidik-20261215-150200.mp4", script)
        assertEquals(
            "the dub screen must show the saved script, not an empty default",
            script,
            activity.scriptTextForTest()
        )
        val root = activity.window.decorView
        for (label in listOf("Script", "A-", "A+", "Width", "Left", "Hide")) {
            assertTrue("the $label control is missing", findButton(root, label))
        }
    }

    @Test
    fun theScriptPanelRendersOverThePicture() {
        val script = "Merry Christmas from Jakarta. I am building small tools on " +
            "my phone this month, and this clip is the first one recorded with the " +
            "words right here on the screen, read while the picture plays."
        val activity = open("bidik-20261215-150300.mp4", script)
        val root = activity.window.decorView
        val w = 1080 / 2
        val h = 2400 / 2
        // Lay out at phone width before any pending main-thread work runs:
        // a later layout pass would put the window back to the host's
        // 320dp default and the render would show that instead.
        root.measure(
            View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY)
        )
        root.layout(0, 0, w, h)
        // The script panel is sized from the picture box, which is only
        // known once the box has been laid out: let the posted pass run
        // and lay out again, the way a second frame would on a phone.
        // One tick, as the phone does 200 ms in: the panel is re-sized to
        // the box that is now known, then the next layout pass shows it.
        activity.tickForTest()
        root.measure(
            View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY)
        )
        root.layout(0, 0, w, h)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        root.draw(Canvas(bmp))
        val out = File("build/reports/bidik-dub-script.png").apply { parentFile?.mkdirs() }
        FileOutputStream(out).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        assertTrue("render missing: $out", out.exists() && out.length() > 5_000)

        val panel = findScrollView(root)
        assertTrue("the script panel must be on screen", panel != null)
        val box = panel?.parent as? View
        val expected = TeleprompterLayout.overlayHeight(box?.height ?: 0)
        assertTrue(
            "panel=${panel?.height} expected=$expected box=${box?.height} " +
                "boxW=${box?.width} text=${findTextView(root, script)?.height}",
            (panel?.height ?: 0) >= expected - 2
        )
        assertTrue(
            "the script text must have laid itself out",
            (findTextView(root, script)?.height ?: 0) > 0
        )
    }

    @Test
    fun aTakeThatReachedTheEndOfThePictureCanStillBeSaved() {
        // The exact state of his screenshot: 0:16 / 0:16, PLAY live, and
        // SAVE DUB grey after the clip had played to its end.
        val activity = open("bidik-20261216-202222-trim.mp4")
        val spool = activity.spoolForTest()
        assertTrue("the take needs somewhere to live", spool != null)
        spool!!.writeAt(0, ShortArray(480) { 1_000 }, 480)

        activity.pictureEndedForTest()

        val root = activity.window.decorView
        assertTrue(
            "a finished take must be savable: ${activity.statusTextForTest()}",
            findButtonView(root, "Save dub")?.isEnabled == true
        )
        assertTrue(
            "the status must say the take is there: ${activity.statusTextForTest()}",
            activity.statusTextForTest().startsWith("recorded")
        )
        assertTrue(
            "the status must not ask him to start again",
            !activity.statusTextForTest().startsWith("press Play")
        )
    }

    companion object {
        fun findTextureView(v: View): TextureView? {
            if (v is TextureView) return v
            if (v is ViewGroup) {
                for (i in 0 until v.childCount) {
                    val found = findTextureView(v.getChildAt(i))
                    if (found != null) return found
                }
            }
            return null
        }

        fun findSurfaceView(v: View): SurfaceView? {
            if (v is SurfaceView) return v
            if (v is ViewGroup) {
                for (i in 0 until v.childCount) {
                    val found = findSurfaceView(v.getChildAt(i))
                    if (found != null) return found
                }
            }
            return null
        }

        fun findScrollView(v: View): android.widget.ScrollView? {
            if (v is android.widget.ScrollView) return v
            if (v is ViewGroup) {
                for (i in 0 until v.childCount) {
                    val found = findScrollView(v.getChildAt(i))
                    if (found != null) return found
                }
            }
            return null
        }

        fun findTextView(v: View, label: String): android.widget.TextView? {
            if (v is android.widget.TextView && v.text.toString() == label) return v
            if (v is ViewGroup) {
                for (i in 0 until v.childCount) {
                    val found = findTextView(v.getChildAt(i), label)
                    if (found != null) return found
                }
            }
            return null
        }

        fun findButtonView(v: View, label: String): Button? {
            if (v is Button && v.text.toString() == label) return v
            if (v is ViewGroup) {
                for (i in 0 until v.childCount) {
                    val found = findButtonView(v.getChildAt(i), label)
                    if (found != null) return found
                }
            }
            return null
        }

        fun findButton(v: View, label: String): Boolean {
            if (v is Button && v.text.toString() == label) return true
            if (v is ViewGroup) {
                for (i in 0 until v.childCount) {
                    if (findButton(v.getChildAt(i), label)) return true
                }
            }
            return false
        }
    }
}
