package com.vanipy.bidik

import android.Manifest
import android.app.Application
import android.content.Intent
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * The sweep runs on its own thread and hands its answer back to the screen
 * through the ticker. That hand-off is the last thing that can touch a screen
 * that is no longer there, or take the microphone back from a take that has
 * started, so it says in the export when it drops its answer instead of
 * starting the meter.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DubProbeDoneArmsTest {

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

    private fun intent(): Intent {
        val dir = RecordingStore.dir(app())
        dir.mkdirs()
        File(dir, "take.mp4").writeBytes(ByteArray(2_048) { it.toByte() })
        shadowOf(app()).grantPermissions(Manifest.permission.RECORD_AUDIO)
        return Intent(app(), DubActivity::class.java)
            .putExtra(DubActivity.EXTRA_SOURCE, "take.mp4")
    }

    private fun open(): DubActivity =
        Robolectric.buildActivity(DubActivity::class.java, intent()).setup().get()

    /**
     * Let the sweep answer, then let the ticker deliver its answer. The sweep
     * counts its latch down just before it posts, so the post can still be on
     * its way when the latch releases: wait for a queued task, then run it.
     */
    private fun theSweepAnswers(activity: DubActivity) {
        field<CountDownLatch>(activity, "probeFinished").await(10, TimeUnit.SECONDS)
        val looper = shadowOf(Looper.getMainLooper())
        // The ticker keeps its own work queued, so "is anything queued" says
        // nothing about the answer: drain, wait, drain again until it lands.
        repeat(40) {
            looper.idle()
            Thread.sleep(5)
        }
    }

    @Test
    fun theMeterStartsWhenTheSweepAnswers() {
        val activity = open()
        sweepAgain(activity)

        theSweepAnswers(activity)

        assertNotNull("the sweep answered and the meter never started",
            field<Any?>(activity, "meterRunner"))
        assertFalse("a sweep that answered said it dropped its answer",
            DiagLog.fullText(app()).contains("meter_skipped"))
    }

    /** A sweep answering now, on the screen's own path. */
    private fun sweepAgain(activity: DubActivity) {
        val m = DubActivity::class.java.getDeclaredMethod("startBackgroundProbe")
        m.isAccessible = true
        m.invoke(activity)
    }

    @Test
    fun aScreenOnItsWayOutDropsTheSweepAnswer() {
        val activity = open()
        // The window is closing while a sweep is still out: its answer lands
        // after the screen has started to go.
        activity.finish()
        sweepAgain(activity)

        theSweepAnswers(activity)

        assertTrue("a screen on its way out took the sweep's answer and started the meter: ${DiagLog.fullText(app())}",
            DiagLog.fullText(app()).contains("meter_skipped"))
    }

    @Test
    fun aTakeInProgressDropsTheSweepAnswer() {
        val activity = open()
        setField(activity, "recorderStarted", true)

        theSweepAnswers(activity)

        assertTrue("a take in progress had the sweep's answer put back on top of it: ${DiagLog.fullText(app())}",
            DiagLog.fullText(app()).contains("meter_skipped"))
    }
}
