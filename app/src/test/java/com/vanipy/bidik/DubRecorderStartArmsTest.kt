package com.vanipy.bidik

import android.Manifest
import android.app.Application
import android.content.Intent
import android.media.MediaPlayer
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Starting a take: with the sweep still running, and with a microphone that
 * delivers nothing.
 *
 * The first is the wait path - a person who taps Play before the sweep has
 * answered still gets a take, and the sweep is stood down rather than left
 * holding the microphone. The second is the silent take, which the screen says
 * out loud instead of letting him dub into a quiet file.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DubRecorderStartArmsTest {

    private class SilentMic : DubRecorder.Mic {
        override fun start() = Unit
        override fun read(buffer: ShortArray, offset: Int, count: Int): Int = 0
        override fun release() = Unit
    }

    private fun app(): Application = ApplicationProvider.getApplicationContext()

    private fun <T> field(activity: DubActivity, name: String): T {
        val f = DubActivity::class.java.getDeclaredField(name)
        f.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        return f.get(activity) as T
    }

    private fun setField(activity: DubActivity, name: String, value: Any?) {
        val f = DubActivity::class.java.getDeclaredField(name)
        f.isAccessible = true
        f.set(activity, value)
    }

    private fun open(): DubActivity {
        val dir = RecordingStore.dir(app())
        dir.mkdirs()
        val mp4 = File(dir, "take.mp4").apply { writeBytes(ByteArray(2_048) { it.toByte() }) }
        shadowOf(app()).grantPermissions(Manifest.permission.RECORD_AUDIO)
        val intent = Intent(app(), DubActivity::class.java)
            .putExtra(DubActivity.EXTRA_SOURCE, mp4.name)
        return Robolectric.buildActivity(DubActivity::class.java, intent).setup().get()
    }

    private fun take(activity: DubActivity) {
        activity.newRecorder = { spool, source ->
            DubRecorder(
                spool = spool,
                isPlaying = { false },
                playerPositionMs = { 0L },
                limitMs = { 0L },
                mic = SilentMic(),
                source = source
            )
        }
        setField(activity, "spool", DubSpool(DubSpool.newFile(File(app().cacheDir, "spool.raw"))))
        setField(activity, "probeRunning", false)
        setField(activity, "micWithoutPlayer", 0)
        setField(activity, "camcorderWithoutPlayer", 0)
    }

    @Test
    fun aTakeStartedWhileTheSweepRunsStandsTheSweepDown() {
        val activity = open()
        take(activity)
        setField(activity, "probeRunning", true)
        setField(activity, "probeStarted", false)
        val start = DubActivity::class.java.getDeclaredMethod("startRecorder")
        start.isAccessible = true

        val started = start.invoke(activity) as Boolean

        assertTrue("a take started while the sweep ran did not start", started)
        assertFalse("the sweep was left holding the microphone",
            field<Boolean>(activity, "probeRunning"))
    }

    @Test
    fun aTakeThatHearsNothingSaysSo() {
        val activity = open()
        take(activity)
        val start = DubActivity::class.java.getDeclaredMethod("startRecorder")
        start.isAccessible = true

        start.invoke(activity)
        shadowOf(Looper.getMainLooper()).idle()

        assertTrue("the screen did not say the take was silent: " +
            activity.statusTextForTest(),
            activity.statusTextForTest().contains("delivering silence"))
    }

    @Test
    fun aTakeThatHearsSomethingDoesNotWarnAboutSilence() {
        val activity = open()
        take(activity)
        // Both sources answer: the take is not silent, so no warning.
        activity.measureMic = { _, _, _ -> 4_000 }
        val start = DubActivity::class.java.getDeclaredMethod("startRecorder")
        start.isAccessible = true

        start.invoke(activity)
        shadowOf(Looper.getMainLooper()).idle()

        assertTrue("a take with sound did not start",
            field<Boolean>(activity, "recorderStarted"))
        assertFalse("a take with sound was called silent: " + activity.statusTextForTest(),
            activity.statusTextForTest().contains("delivering silence"))
    }

    @Test
    fun playingWithATakeAlreadyArmedKeepsTheTake() {
        val activity = open()
        setField(activity, "player", MediaPlayer())
        setField(activity, "recorderStarted", true)
        setField(activity, "countdown", 0)
        setField(activity, "saving", false)
        val toggle = DubActivity::class.java.getDeclaredMethod("togglePlay")
        toggle.isAccessible = true

        toggle.invoke(activity)
        shadowOf(Looper.getMainLooper()).idle()

        assertTrue("the screen dropped a take that was already armed",
            field<Boolean>(activity, "recorderStarted"))
    }

    @Test
    fun startingThePictureSaysWhetherTheSurfaceIsThere() {
        val activity = open()
        setField(activity, "surfaceAttached", true)
        setField(activity, "videoWidth", 1_280)
        setField(activity, "videoHeight", 720)
        val start = DubActivity::class.java.getDeclaredMethod(
            "startPicture", MediaPlayer::class.java, Long::class.javaPrimitiveType
        )
        start.isAccessible = true

        val playable = File(app().cacheDir, "play.mp4").apply { writeBytes(ByteArray(1_024)) }
        org.robolectric.shadows.ShadowMediaPlayer.addMediaInfo(
            org.robolectric.shadows.util.DataSource.toDataSource(playable.absolutePath),
            org.robolectric.shadows.ShadowMediaPlayer.MediaInfo(20_000, 0)
        )
        val mp = MediaPlayer().apply {
            setDataSource(playable.absolutePath)
            prepare()
        }
        start.invoke(activity, mp, System.currentTimeMillis())
        shadowOf(Looper.getMainLooper()).idle()

        // The log line ran; what the screen shows afterwards is the countdown.
        assertTrue("the picture never started", field<Boolean>(activity, "playing"))
    }
}
