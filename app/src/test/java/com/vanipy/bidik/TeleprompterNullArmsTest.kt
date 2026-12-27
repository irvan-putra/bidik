package com.vanipy.bidik

import android.Manifest
import android.app.Application
import android.content.res.Configuration
import android.os.Looper
import android.view.SurfaceView
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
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
