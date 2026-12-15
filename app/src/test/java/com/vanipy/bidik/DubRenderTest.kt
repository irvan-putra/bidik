package com.vanipy.bidik

import android.Manifest
import android.app.Application
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.CheckBox
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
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
 * The dub entry point and screen, rendered with real Skia at phone width
 * and written as PNGs for pixel inspection - the same no-device pattern
 * as the other render tests.
 *
 * What this shows: the Dub action exists on a saved MP4 and only there,
 * the dub screen carries Play, Save dub and the headphones note, and Save
 * stays unavailable until something has been recorded. What it cannot
 * show: a camera-less, microphone-less host records nothing, so the
 * recording, the sync and the muxed file are not exercised here.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DubRenderTest {

    private fun app(): Application = ApplicationProvider.getApplicationContext()

    private fun aRecording(name: String = "bidik-20261215-120000.mp4"): File {
        val dir = RecordingStore.dir(app())
        dir.mkdirs()
        return File(dir, name).apply { writeBytes(ByteArray(2048) { it.toByte() }) }
    }

    private fun render(activity: android.app.Activity, name: String): View {
        val root = activity.window.decorView
        val w = 1080 / 2
        val h = 2400 / 2
        root.measure(
            View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY)
        )
        root.layout(0, 0, w, h)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        root.draw(Canvas(bmp))
        val out = File("build/reports/$name").apply { parentFile?.mkdirs() }
        FileOutputStream(out).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        assertTrue("render missing: $out", out.exists() && out.length() > 5_000)
        return root
    }

    @Test
    fun aSavedVideoOffersDubAndAGifDoesNot() {
        val mp4 = aRecording()
        val gif = File(RecordingStore.dir(app()), "bidik-20261215-120001.gif").apply {
            writeBytes(ByteArray(1024) { it.toByte() })
        }
        val activity = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        Thread.sleep(1_500)
        val root = render(activity, "bidik-dub-main.png")
        assertTrue("a saved MP4 must offer Dub", findButton(root, "Dub"))
        assertTrue("Trim must stay on the row", findButton(root, "Trim"))
        assertTrue("View must stay on the row", findButton(root, "View"))
        assertTrue("Share must stay on the row", findButton(root, "Share"))
        assertTrue("Delete must stay on the row", findButton(root, "Delete"))
        assertTrue("a saved MP4 must offer a louder copy", findButton(root, "Louder"))

        // A GIF has no picture track to dub over: the row must not offer it.
        mp4.delete()
        activity.renderRecordSection()
        assertFalse("a GIF must not offer Dub", findButton(activity.window.decorView, "Dub"))
        assertFalse(
            "a GIF has no sound track to raise",
            findButton(activity.window.decorView, "Louder")
        )
        assertTrue("the GIF still offers Share", findButton(activity.window.decorView, "Share"))
        gif.delete()
    }

    @Test
    fun theDubScreenShowsPlaySaveAndTheOldSoundToggle() {
        val mp4 = aRecording("bidik-20261215-120500.mp4")
        shadowOf(app()).grantPermissions(Manifest.permission.RECORD_AUDIO)
        // The host has no video decoder; give the player a stand-in file.
        ShadowMediaPlayer.addMediaInfo(
            org.robolectric.shadows.util.DataSource.toDataSource(mp4.absolutePath),
            ShadowMediaPlayer.MediaInfo(20_000, 0)
        )
        val intent = Intent(app(), DubActivity::class.java)
            .putExtra(DubActivity.EXTRA_SOURCE, mp4.name)
        val activity = Robolectric.buildActivity(DubActivity::class.java, intent).setup().get()
        shadowOf(android.os.Looper.getMainLooper()).idle()
        val root = render(activity, "bidik-dub-screen.png")

        assertTrue("the screen must name the file it dubs", findText(root, "Dub ${mp4.name}"))
        assertTrue("Play must be there", findButton(root, "Play"))
        assertTrue("Save dub must be there", findButton(root, "Save dub"))
        assertTrue("Close must be there", findButton(root, "Close"))
        val toggle = findCheckBox(root, "Hear the old sound")
        assertTrue("the old-sound toggle must be on screen", toggle != null)
        assertTrue(
            "the old sound must be off until he asks for it",
            toggle?.isChecked == false
        )
        val boost = findCheckBox(root, "Make the voice louder")
        assertTrue("the louder-voice option must be on screen", boost != null)
        assertTrue(
            "the voice is made louder unless he turns it off",
            boost?.isChecked == true
        )
        assertTrue(
            "the note must say the old sound is muted",
            findTextStarting(root, "The old sound is muted")
        )
        assertTrue(
            "Play must be usable once the recording is open",
            findButtonView(root, "Play")?.isEnabled == true
        )
        assertTrue("the length must be shown", findText(root, "0:00 / 0:20"))
        assertTrue(
            "Save must wait until something was recorded",
            findButtonView(root, "Save dub")?.isEnabled == false
        )
        mp4.delete()
    }

    companion object {
        fun findButton(v: View, label: String): Boolean {
            if (v is Button && v.text.toString() == label) return true
            if (v is ViewGroup) {
                for (i in 0 until v.childCount) if (findButton(v.getChildAt(i), label)) return true
            }
            return false
        }

        fun findCheckBox(v: View, label: String): CheckBox? {
            if (v is CheckBox && v.text.toString() == label) return v
            if (v is ViewGroup) {
                for (i in 0 until v.childCount) {
                    val found = findCheckBox(v.getChildAt(i), label)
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

        fun findText(v: View, label: String): Boolean {
            if (v is TextView && v.text.toString() == label) return true
            if (v is ViewGroup) {
                for (i in 0 until v.childCount) if (findText(v.getChildAt(i), label)) return true
            }
            return false
        }

        fun findTextStarting(v: View, prefix: String): Boolean {
            if (v is TextView && v.text.toString().startsWith(prefix)) return true
            if (v is ViewGroup) {
                for (i in 0 until v.childCount) {
                    if (findTextStarting(v.getChildAt(i), prefix)) return true
                }
            }
            return false
        }
    }
}
