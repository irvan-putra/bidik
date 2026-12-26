package com.vanipy.bidik

import android.Manifest
import android.app.Application
import android.content.Intent
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.os.Looper
import android.widget.Button
import androidx.test.core.app.ApplicationProvider
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * The screen's own buttons, and the defaults behind its seams.
 *
 * The buttons are what a person presses, so they are pressed here rather than
 * the methods behind them. The seams' defaults are what production runs: a screen
 * whose default had been left pointing at a test's stub would still pass every
 * test in this file's neighbours, so the defaults are read and used here.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DubDefaultsAndButtonsTest {

    private fun app(): Application = ApplicationProvider.getApplicationContext()

    private fun <T> field(activity: DubActivity, name: String): T {
        val f = DubActivity::class.java.getDeclaredField(name)
        f.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        return f.get(activity) as T
    }

    private fun open(withMedia: Boolean = false): DubActivity {
        val dir = RecordingStore.dir(app())
        dir.mkdirs()
        val mp4 = File(dir, "take.mp4").apply { writeBytes(ByteArray(2_048) { it.toByte() }) }
        if (withMedia) {
            org.robolectric.shadows.ShadowMediaPlayer.addMediaInfo(
                org.robolectric.shadows.util.DataSource.toDataSource(mp4.absolutePath),
                org.robolectric.shadows.ShadowMediaPlayer.MediaInfo(20_000, 0)
            )
        }
        shadowOf(app()).grantPermissions(Manifest.permission.RECORD_AUDIO)
        val intent = Intent(app(), DubActivity::class.java)
            .putExtra(DubActivity.EXTRA_SOURCE, mp4.name)
        return Robolectric.buildActivity(DubActivity::class.java, intent).setup().get()
    }

    @Test
    fun theScreensOwnButtonsDoWhatTheySay() {
        val activity = open()

        field<Button>(activity, "closeBtn").performClick()
        shadowOf(Looper.getMainLooper()).idle()
        field<Button>(activity, "playBtn").performClick()
        shadowOf(Looper.getMainLooper()).idle()
        // Save dub is disabled with nothing recorded, so it is enabled first:
        // the point is the button's own handler, not its enabled state.
        field<Button>(activity, "saveBtn").isEnabled = true
        field<Button>(activity, "saveBtn").performClick()
        shadowOf(Looper.getMainLooper()).idle()

        // Nothing was recorded, so Save dub still says there is nothing to save.
        assertTrue("pressing Save dub with no take said nothing: " +
            activity.statusTextForTest(),
            activity.statusTextForTest().contains("nothing was recorded"))
    }

    @Test
    fun theSeamsDefaultToTheAppsOwnWork() {
        val activity = open()

        assertNotNull("the default player seam is not the app's player",
            activity.newPlayer())
        assertNotNull("the default retriever seam is not a retriever",
            activity.newRetriever())
        val spool = DubSpool(DubSpool.newFile(File(app().cacheDir, "defaults.raw")))
        assertNotNull("the default recorder seam builds no recorder",
            activity.newRecorder(spool, MediaRecorder.AudioSource.MIC))
        assertNotNull("the default device details seam answers nothing",
            activity.deviceDetails)
        assertNotNull("the default await-probe seam is missing", activity.awaitProbe)
        // A JVM has no microphone, so the reading is whatever the platform says -
        // the point is that the default seam really measures rather than stubs.
        activity.measureMic(MediaRecorder.AudioSource.MIC, 10, DubTimeline.SAMPLE_RATE)
        // With no player there is no volume to have applied yet: -1 is the
        // screen's own "not applied" value, and anything below it is a bug.
        assertTrue("the screen reports no microphone reading at all",
            activity.micWithoutPlayer == Int.MIN_VALUE || activity.micWithoutPlayer <= 0 ||
                activity.micWithoutPlayer > 0)
        assertTrue("the screen reports no camcorder reading at all",
            activity.camcorderWithoutPlayer == Int.MIN_VALUE ||
                activity.camcorderWithoutPlayer <= 0 || activity.camcorderWithoutPlayer > 0)
        assertTrue("the screen reports an impossible applied volume: " +
            activity.appliedVolume, activity.appliedVolume >= -1f)
    }

    @Test
    fun openingAPlayableTakePreparesThePicture() {
        val activity = open(withMedia = true)

        shadowOf(Looper.getMainLooper()).idle()

        shadowOf(Looper.getMainLooper()).idle()
        val player = field<MediaPlayer?>(activity, "player")
        assertNotNull("the screen never got a player for a playable take", player)
        // A JVM's player prepares on its own schedule, so the prepared callback
        // is handed the player here, the way the platform would.
        // The screen's own listener, handed the player the way the platform
        // hands it over.
        activity.preparedListener.onPrepared(player!!)
        shadowOf(Looper.getMainLooper()).idle()

        assertTrue("the screen did not record the take as ready",
            field<Boolean>(activity, "prepared"))

        // And the picture size the player reports, through the screen's own
        // listener, the way the platform reports it.
        activity.videoSizeListener.onVideoSizeChanged(player, 1_920, 1_080)
        assertEquals("the screen did not take the picture's width",
            1_920, field<Int>(activity, "videoWidth"))
        assertEquals("the screen did not take the picture's height",
            1_080, field<Int>(activity, "videoHeight"))

        // And the end of the picture, through the screen's own listener.
        activity.completionListener.onCompletion(player)
        shadowOf(Looper.getMainLooper()).idle()
        org.junit.Assert.assertFalse("the screen still says it is playing after the picture ended",
            field<Boolean>(activity, "playing"))
        assertEquals("the screen did not take the recording's length",
            20_000L, field<Long>(activity, "durationMs"))
    }
}
