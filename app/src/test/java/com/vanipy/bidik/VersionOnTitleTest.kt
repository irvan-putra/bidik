package com.vanipy.bidik

import android.Manifest
import android.app.Application
import android.content.Intent
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowMediaPlayer
import java.io.File

/**
 * Every screen says which build it is, on its title line, and the home
 * screen's diagnostics moved up there beside it.
 *
 * He asked for both so a bug report can name the version without hunting
 * through settings, and so diagnostics is one tap from the top.
 */
@RunWith(RobolectricTestRunner::class)
class VersionOnTitleTest {

    private val versionLabel = "bidik " + BuildConfig.VERSION_NAME

    private fun app(): Application = ApplicationProvider.getApplicationContext()

    @Test
    fun theHomeScreenTitleCarriesTheVersionAndDiagnostics() {
        val activity = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        Thread.sleep(1_500)
        val root = activity.window.decorView
        val title = findTextView(root, versionLabel)
        assertTrue("the title must show the version: $versionLabel", title != null)
        assertTrue("Diagnostics must still be there", findButton(root, "Diagnostics"))
        assertTrue(
            "Diagnostics must sit on the title line, not at the bottom",
            siblingButton(title!!, "Diagnostics")
        )
    }

    @Test
    fun theDubScreenTitleCarriesTheVersion() {
        val dir = RecordingStore.dir(app())
        dir.mkdirs()
        val mp4 = File(dir, "bidik-20261216-210000.mp4").apply {
            writeBytes(ByteArray(2_048) { it.toByte() })
        }
        shadowOf(app()).grantPermissions(Manifest.permission.RECORD_AUDIO)
        ShadowMediaPlayer.addMediaInfo(
            org.robolectric.shadows.util.DataSource.toDataSource(mp4.absolutePath),
            ShadowMediaPlayer.MediaInfo(20_000, 0)
        )
        val intent = Intent(app(), DubActivity::class.java)
            .putExtra(DubActivity.EXTRA_SOURCE, mp4.name)
        val activity = Robolectric.buildActivity(DubActivity::class.java, intent).setup().get()
        shadowOf(android.os.Looper.getMainLooper()).idle()
        assertTrue(
            "the dub screen must show the version",
            findTextView(activity.window.decorView, versionLabel) != null
        )
        mp4.delete()
    }

    @Test
    fun theCameraScreenCarriesTheVersion() {
        shadowOf(app()).grantPermissions(
            Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO
        )
        val activity = Robolectric.buildActivity(TeleprompterActivity::class.java).setup().get()
        assertTrue(
            "the camera screen must show the version",
            findTextView(activity.window.decorView, versionLabel) != null
        )
    }

    companion object {
        fun findTextView(v: View, label: String): TextView? {
            if (v is TextView && v.text.toString() == label) return v
            if (v is ViewGroup) {
                for (i in 0 until v.childCount) {
                    val found = findTextView(v.getChildAt(i), label)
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

        /** Whether a button sits in the same row as [node]. */
        fun siblingButton(node: View, label: String): Boolean {
            val parent = node.parent as? ViewGroup ?: return false
            return findButton(parent, label)
        }
    }
}
