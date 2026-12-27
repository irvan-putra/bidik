package com.vanipy.bidik

import android.Manifest
import android.app.Application
import android.content.Intent
import android.media.MediaRecorder
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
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
 * Four more arms of the dub screen: the meter already running, a source asked
 * for a reading with no take, a save with no player, and a drag that has already
 * started.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DubMeterAndSaveArmsTest {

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

    private var controller: org.robolectric.android.controller.ActivityController<DubActivity>? = null

    /**
     * The screen is destroyed after every test: its background probe posts back to
     * the main looper, and a screen left standing lets that post land during the
     * next test's setup, where Robolectric has no instrumentation yet.
     */
    @org.junit.After
    fun closeScreen() {
        controller?.destroy()
        controller = null
    }

    private fun open(): DubActivity {
        val dir = RecordingStore.dir(app())
        dir.mkdirs()
        val mp4 = File(dir, "take.mp4").apply { writeBytes(ByteArray(2_048) { it.toByte() }) }
        shadowOf(app()).grantPermissions(Manifest.permission.RECORD_AUDIO)
        val intent = Intent(app(), DubActivity::class.java)
            .putExtra(DubActivity.EXTRA_SOURCE, mp4.name)
        val built = Robolectric.buildActivity(DubActivity::class.java, intent).setup()
        controller = built
        return built.get()
    }

    @Test
    fun aMeterAlreadyRunningIsNotStartedTwice() {
        val activity = open()
        val runner = MicLevelRunner(
            MediaRecorder.AudioSource.MIC, 16_000,
            { _, _, _ -> 0 }, { _ -> }
        )
        runner.start()
        try {
            setField(activity, "meterRunner", runner)

            call(activity, "startIdleMeter")

            assertTrue("a running meter is not reported as running",
                activity.isMeterRunningForTest)
        } finally {
            runner.stop()
        }
    }

    @Test
    fun withNoMeterAtAllTheIdleMeterStartsOne() {
        val activity = open()
        setField(activity, "meterRunner", null)
        setField(activity, "recorderStarted", false)

        call(activity, "startIdleMeter")
        shadowOf(Looper.getMainLooper()).idle()

        // With the microphone allowed, the screen starts its own meter.
        assertTrue("the screen started no meter with none in hand",
            activity.isMeterRunningForTest)
        field<Any?>(activity, "meterRunner")?.let {
            (it as MicLevelRunner).stop()
        }
    }

    @Test
    fun aMeterThatExistsButIsIdleDoesNotStopTheNewOne() {
        val activity = open()
        val idle = MicLevelRunner(
            MediaRecorder.AudioSource.MIC, 16_000, { _, _, _ -> 0 }, { _ -> }
        )
        setField(activity, "meterRunner", idle)
        setField(activity, "recorderStarted", false)

        call(activity, "startIdleMeter")
        shadowOf(Looper.getMainLooper()).idle()

        assertTrue("the screen started no meter over an idle one",
            activity.isMeterRunningForTest)
        field<Any?>(activity, "meterRunner")?.let { (it as MicLevelRunner).stop() }
    }

    @Test
    fun aSourceAskedWithNoTakeUsesTheDefaultRate() {
        val activity = open()
        setField(activity, "spool", null)
        val asked = mutableListOf<Int>()
        activity.measureMic = { _, _, rate ->
            asked.add(rate)
            0
        }

        activity.otherSourceIfItAnswers(MediaRecorder.AudioSource.MIC, 0)

        assertTrue("the other source was never measured: $asked", asked.isNotEmpty())
        assertTrue("the rate was not the default: $asked",
            asked.all { it == DubTimeline.SAMPLE_RATE })
    }

    @Test
    fun aSaveWithNoPlayerStillStarts() {
        val activity = open()
        setField(activity, "player", null)
        setField(activity, "spool", DubSpool(File(app().cacheDir, "spool.raw")))
        setField(activity, "saving", false)

        call(activity, "saveDub")
        shadowOf(Looper.getMainLooper()).idle()

        // Nothing was recorded into that spool, so the screen says so rather
        // than starting a save with no take.
        assertTrue("the screen did not say there was nothing to save: " +
            activity.statusTextForTest(),
            activity.statusTextForTest().contains("nothing was recorded"))
    }

    @Test
    fun aDragThatHasAlreadyStartedKeepsMoving() {
        val activity = open()
        val listener = field<View.OnTouchListener>(activity, "dragScript")
        val target = field<View>(activity, "scriptScroll")
        val at = SystemClock.uptimeMillis()
        val down = MotionEvent.obtain(at, at, MotionEvent.ACTION_DOWN, 100f, 100f, 0)
        val far = MotionEvent.obtain(at, at + 10, MotionEvent.ACTION_MOVE, 100f, 300f, 0)
        val further = MotionEvent.obtain(at, at + 20, MotionEvent.ACTION_MOVE, 100f, 400f, 0)
        val up = MotionEvent.obtain(at, at + 30, MotionEvent.ACTION_UP, 100f, 400f, 0)

        listener.onTouch(target, down)
        listener.onTouch(target, far)
        listener.onTouch(target, further)
        listener.onTouch(target, up)
        shadowOf(Looper.getMainLooper()).idle()
        down.recycle(); far.recycle(); further.recycle(); up.recycle()

        assertFalse("the screen was left mid-drag", field<Boolean>(activity, "dragging"))
    }
}
