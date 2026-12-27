package com.vanipy.bidik

import android.Manifest
import android.app.Application
import android.content.res.Configuration
import android.os.Looper
import android.view.SurfaceView
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * The screen's "nothing is there yet" arms: no meter running, no meter to stop
 * on the way out, and a configuration change with a preview up.
 *
 * Each of these is the ordinary state rather than an odd one - a screen that
 * has just opened has no meter - and each was the side of its condition the
 * device run never took, because the tests that reach those lines all had the
 * other state in place.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TeleprompterNullArmsTest {

    private fun app(): Application = ApplicationProvider.getApplicationContext()

    private fun <T> field(activity: TeleprompterActivity, name: String): T {
        val f = TeleprompterActivity::class.java.getDeclaredField(name)
        f.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        return f.get(activity) as T
    }

    private fun setField(activity: TeleprompterActivity, name: String, value: Any?) {
        val f = TeleprompterActivity::class.java.getDeclaredField(name)
        f.isAccessible = true
        f.set(activity, value)
    }

    private fun screen(): TeleprompterActivity {
        shadowOf(app()).grantPermissions(
            Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO
        )
        return Robolectric.buildActivity(TeleprompterActivity::class.java).setup().get()
    }

    /**
     * The screen starts its idle meter while it is up and lets it go when it
     * goes behind another app, so "no runner" is the state it is in from then
     * on - which is the side of the getter's condition the device run never
     * took, because every test read it while the screen was in front.
     */
    @Test
    fun theMeterStopsBeingReadWhenTheScreenGoesBehindAnotherApp() {
        val controller = Robolectric.buildActivity(TeleprompterActivity::class.java).setup()
        val activity = controller.get()

        controller.pause().stop()

        assertFalse(
            "a screen behind another app claimed it was still reading the microphone",
            activity.isMeterRunningForTest
        )
    }

    /** The same state on the way out: a screen stopped first, then destroyed. */
    @Test
    fun aScreenThatStoppedBeforeItWasDestroyedCanStillBeDestroyed() {
        val controller = Robolectric.buildActivity(TeleprompterActivity::class.java).setup()
        controller.pause().stop()

        controller.destroy()
    }

    /** A mic test that has finished: the field still holds its thread, the thread is dead. */
    private fun finishedThread(): Thread = Thread {}.apply { start(); join() }

    /**
     * The countdown's guard asks whether a microphone test is still running.
     * A test that has finished leaves its thread behind, dead, and that is the
     * side of the question the device run never took: the thread is there, and
     * it is not listening any more, so the countdown goes ahead.
     */
    @Test
    fun aCountdownStartsOnceTheMicrophoneTestHasFinished() {
        val activity = screen()
        setField(activity, "micTestThread", finishedThread())

        val m = TeleprompterActivity::class.java.getDeclaredMethod("beginCountdown")
        m.isAccessible = true
        m.invoke(activity)

        assertTrue(
            "a finished microphone test still blocked the countdown",
            field<Boolean>(activity, "counting")
        )
    }

    /** The same state on the microphone test's own path: it starts again. */
    @Test
    fun aMicrophoneTestStartsAgainOnceTheLastOneHasFinished() {
        val activity = screen()
        setField(activity, "micTestThread", finishedThread())

        activity.startMicTest()

        assertFalse(
            "the microphone test button was left usable while it listens",
            field<android.widget.Button>(activity, "micTestBtn").isEnabled
        )
    }

    @Test
    fun aConfigurationChangeWithAPreviewUpReshapesThePicture() {
        val activity = screen()
        val preview = field<SurfaceView>(activity, "previewView")
        val before = preview.layoutParams
        setField(activity, "chosen", CameraSizes.Size(720, 1280))

        activity.onConfigurationChanged(Configuration())
        shadowOf(Looper.getMainLooper()).idle()

        assertNotSame(
            "a configuration change with a preview up left the picture at its old shape",
            before, preview.layoutParams
        )
    }
}
