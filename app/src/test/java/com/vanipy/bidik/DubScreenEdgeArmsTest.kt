package com.vanipy.bidik

import android.Manifest
import android.app.Application
import android.content.Intent
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import androidx.test.core.app.ApplicationProvider
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Three more edges of the dub screen: a sweep that has answered, a touch that
 * never becomes a drag, and the time line with a surface attached.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DubScreenEdgeArmsTest {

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
    fun aSweepThatHasAnsweredIsDone() {
        val activity = open()
        // The screen's own sweep counts the latch down when it answers.
        val latch = field<java.util.concurrent.CountDownLatch>(activity, "probeFinished")
        latch.countDown()

        assertTrue("a sweep that answered does not report itself done",
            activity.isProbeDone)
    }

    @Test
    fun aTouchThatNeverMovesIsNotADrag() {
        val activity = open()
        val listener = field<View.OnTouchListener>(activity, "dragScript")
        val target = field<View>(activity, "scriptScroll")
        val at = SystemClock.uptimeMillis()
        val down = MotionEvent.obtain(at, at, MotionEvent.ACTION_DOWN, 100f, 100f, 0)
        val move = MotionEvent.obtain(at, at + 10, MotionEvent.ACTION_MOVE, 101f, 100f, 0)
        val up = MotionEvent.obtain(at, at + 20, MotionEvent.ACTION_UP, 101f, 100f, 0)

        listener.onTouch(target, down)
        listener.onTouch(target, move)
        listener.onTouch(target, up)
        shadowOf(Looper.getMainLooper()).idle()
        down.recycle()
        move.recycle()
        up.recycle()

        assertFalse("a touch that barely moved was treated as a drag",
            field<Boolean>(activity, "dragging"))
    }

    @Test
    fun theTimeLineWithASurfaceAttachedReadsTheClock() {
        val activity = open()
        setField(activity, "surfaceAttached", true)
        setField(activity, "spool", null)

        call(activity, "refreshTime")
        shadowOf(Looper.getMainLooper()).idle()

        assertTrue("the time line said nothing with a surface attached",
            activity.statusTextForTest().isNotEmpty())
    }

    @Test
    fun aStalledPictureSaysSoAndSaysWhetherTheSurfaceIsThere() {
        val activity = open()
        setField(activity, "playing", true)
        setField(activity, "player", null)
        setField(activity, "stalledReported", false)
        setField(activity, "surfaceAttached", true)
        setField(activity, "playStartedAt",
            android.os.SystemClock.elapsedRealtime() - 10_000L)

        call(activity, "refreshTime")
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals("the picture is not moving - the sound is still being recorded",
            activity.statusTextForTest())
        assertTrue("the stall was not reported once",
            field<Boolean>(activity, "stalledReported"))

        // The second refresh must not say it again.
        val after = activity.statusTextForTest()
        call(activity, "refreshTime")
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals("the stall was reported twice", after, activity.statusTextForTest())
    }
}
