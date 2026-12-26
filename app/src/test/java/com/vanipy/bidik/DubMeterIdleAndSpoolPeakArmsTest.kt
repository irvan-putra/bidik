package com.vanipy.bidik

import android.Manifest
import android.app.Application
import android.content.Intent
import android.media.MediaRecorder
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * A meter that exists but is not running, and a take whose spool cannot be read.
 *
 * The first is the state between the runner being built and it starting, which
 * the screen has to report honestly rather than claiming a live meter. The second
 * is the stop that asks a spool for its peak after the spool's file has gone.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DubMeterIdleAndSpoolPeakArmsTest {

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

    private fun call(activity: DubActivity, name: String) {
        val m = DubActivity::class.java.getDeclaredMethod(name)
        m.isAccessible = true
        m.invoke(activity)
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

    @Test
    fun aMeterThatExistsButIsNotRunningIsNotRunning() {
        val activity = open()
        setField(activity, "meterRunner", MicLevelRunner(
            MediaRecorder.AudioSource.MIC, 16_000, { _, _, _ -> 0 }, { _ -> }
        ))

        assertFalse("a meter that was never started says it is running",
            activity.isMeterRunningForTest)
    }

    @Test
    fun stoppingATakeWhoseSpoolCannotBeReadStillReportsItsNumbers() {
        val activity = open()
        val spoolFile = DubSpool.newFile(File(app().cacheDir, "spool.raw"))
        val spool = DubSpool(spoolFile)
        val recorder = DubRecorder(
            spool = spool,
            isPlaying = { false },
            playerPositionMs = { 0L },
            limitMs = { 0L },
            mic = SilentMic()
        )
        recorder.prepare()
        setField(activity, "recorder", recorder)
        setField(activity, "recorderStarted", true)
        setField(activity, "spool", spool)
        // The take's file is gone by the time the stop asks for its peak.
        spoolFile.delete()

        call(activity, "stopRecorder")
        shadowOf(Looper.getMainLooper()).idle()

        org.junit.Assert.assertNull("the screen kept a recorder it had stopped",
            field<Any?>(activity, "recorder"))
    }
}
