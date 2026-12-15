package com.vanipy.bidik

import android.Manifest
import android.app.Application
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowMediaPlayer
import java.io.File

/**
 * The old sound while dubbing: he asked for it to be off, so the
 * microphone records him instead of the speaker.
 *
 * The rule is checked on its own and then through the screen that uses
 * it, so "muted by default while recording" is a behaviour that fails if
 * the wiring is removed, not a comment.
 */
@RunWith(RobolectricTestRunner::class)
class DubAudioTest {

    private fun app(): Application = ApplicationProvider.getApplicationContext()

    @Test
    fun aTakeSilencesTheOldSound() {
        assertEquals(0f, DubAudio.playerVolume(recording = true, hearOldSound = false))
    }

    @Test
    fun theGuideTrackBringsTheOldSoundBack() {
        assertEquals(1f, DubAudio.playerVolume(recording = true, hearOldSound = true))
    }

    @Test
    fun nothingIsMutedWhenNoTakeIsRunning() {
        assertEquals(1f, DubAudio.playerVolume(recording = false, hearOldSound = false))
        assertEquals(1f, DubAudio.playerVolume(recording = false, hearOldSound = true))
    }

    @Test
    fun theToggleStartsOff() {
        assertFalse(
            "the old sound must be off until he asks for it",
            RecordOptions.dubSoundAudible(app())
        )
    }

    @Test
    fun recordingMutesThePlayerWithTheToggleOff() {
        val activity = dubScreen("bidik-20261215-140000.mp4")
        assertEquals(
            "the player must be silent while a take is recorded",
            0f,
            activity.appliedVolumeFor(recording = true)
        )
    }

    @Test
    fun turningTheToggleOnKeepsTheOldSound() {
        RecordOptions.setDubSoundAudible(app(), true)
        val activity = dubScreen("bidik-20261215-140001.mp4")
        assertEquals(
            "with the guide track on, the old sound plays at full volume",
            1f,
            activity.appliedVolumeFor(recording = true)
        )
    }

    @Test
    fun aPausedDubIsAudibleAgain() {
        val activity = dubScreen("bidik-20261215-140002.mp4")
        assertEquals(
            "outside a take the player is not muted",
            1f,
            activity.appliedVolumeFor(recording = false)
        )
    }

    private fun dubScreen(name: String): DubActivity {
        val dir = RecordingStore.dir(app())
        dir.mkdirs()
        val mp4 = File(dir, name).apply { writeBytes(ByteArray(2048) { it.toByte() }) }
        shadowOf(app()).grantPermissions(Manifest.permission.RECORD_AUDIO)
        ShadowMediaPlayer.addMediaInfo(
            org.robolectric.shadows.util.DataSource.toDataSource(mp4.absolutePath),
            ShadowMediaPlayer.MediaInfo(20_000, 0)
        )
        val intent = Intent(app(), DubActivity::class.java)
            .putExtra(DubActivity.EXTRA_SOURCE, mp4.name)
        val activity = Robolectric.buildActivity(DubActivity::class.java, intent).setup().get()
        shadowOf(android.os.Looper.getMainLooper()).idle()
        mp4.delete()
        return activity
    }
}
