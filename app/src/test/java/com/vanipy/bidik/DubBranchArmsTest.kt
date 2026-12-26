package com.vanipy.bidik

import android.Manifest
import android.app.Application
import android.content.Intent
import android.os.Looper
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
 * The dub screen's other side of each question.
 *
 * Every line of this screen already runs; what is left is the arm where the thing
 * is absent - no meter, no recorder, no take, no player - and the screen has to
 * say something sensible instead of guessing. These are those arms.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DubBranchArmsTest {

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

    @Test
    fun withNoMeterRunningTheScreenSaysSo() {
        val activity = open()
        setField(activity, "meterRunner", null)

        assertFalse("a screen with no meter claims one is running",
            activity.isMeterRunningForTest)
    }

    @Test
    fun withNoRecorderTheRouteIsNone() {
        val activity = open()
        setField(activity, "recorder", null)

        assertEquals("a screen with no recorder reported a route", 0,
            activity.recorderRouteForTest())
    }

    @Test
    fun aSweepThatHasNotAnsweredIsNotDone() {
        // The activity is never created, so the sweep thread never starts and its
        // latch never counts down: this is the "not answered yet" arm.
        val activity = Robolectric.buildActivity(DubActivity::class.java).get()

        assertFalse("a sweep that never ran reports it has answered",
            activity.isProbeDone)
    }

    @Test
    fun savingTwiceDoesNotSaveTwice() {
        val activity = open()
        setField(activity, "saving", true)
        val save = DubActivity::class.java.getDeclaredMethod("saveDub")
        save.isAccessible = true

        // Already saving: the second call returns before touching anything.
        save.invoke(activity)

        assertTrue("the screen dropped its saving flag while a save was running",
            field<Boolean>(activity, "saving"))
    }

    @Test
    fun aSaveWithNoTakeReturnsWithoutSayingAnything() {
        val activity = open()
        setField(activity, "source", null)
        setField(activity, "saving", false)
        val before = activity.statusTextForTest()
        val save = DubActivity::class.java.getDeclaredMethod("saveDub")
        save.isAccessible = true

        save.invoke(activity)
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals("a save with no take changed the status", before,
            activity.statusTextForTest())
    }

    @Test
    fun aSaveWithNoSpoolReturnsWithoutSayingAnything() {
        val activity = open()
        setField(activity, "spool", null)
        setField(activity, "saving", false)
        val before = activity.statusTextForTest()
        val save = DubActivity::class.java.getDeclaredMethod("saveDub")
        save.isAccessible = true

        save.invoke(activity)
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals("a save with no spool changed the status", before,
            activity.statusTextForTest())
    }
}
