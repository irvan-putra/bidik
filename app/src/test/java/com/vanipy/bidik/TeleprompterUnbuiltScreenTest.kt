package com.vanipy.bidik

import android.hardware.camera2.CameraDevice
import android.view.Surface
import android.view.SurfaceView
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito.mock
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner

/**
 * The screen with no preview view.
 *
 * The preview view is created by the builder, and every path that needs it says
 * so with a null check instead of a lateinit throw. Each of those checks is a
 * branch, and this is the state that takes it: a screen whose preview is gone.
 * Nothing here should do anything, and nothing should throw.
 */
@RunWith(RobolectricTestRunner::class)
class TeleprompterUnbuiltScreenTest {

    private fun withoutPreview(): TeleprompterActivity {
        val activity = Robolectric.buildActivity(TeleprompterActivity::class.java).setup().get()
        val f = TeleprompterActivity::class.java.getDeclaredField("previewView")
        f.isAccessible = true
        f.set(activity, null)
        return activity
    }

    private fun <T> field(activity: TeleprompterActivity, name: String): T {
        val f = TeleprompterActivity::class.java.getDeclaredField(name)
        f.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        return f.get(activity) as T
    }

    private fun call(
        activity: TeleprompterActivity,
        name: String,
        types: Array<Class<*>>,
        vararg args: Any?
    ) {
        val m = TeleprompterActivity::class.java.getDeclaredMethod(name, *types)
        m.isAccessible = true
        m.invoke(activity, *args)
    }

    private class FakeHandle : TeleprompterActivity.SessionHandle {
        override fun repeatingRequest(template: Int, targets: List<Surface>) {}
        override fun close() {}
    }

    @Test
    fun thePreviewShapeIsNotAppliedWithoutAPreview() {
        val activity = withoutPreview()

        call(activity, "applyPreviewShape", arrayOf(CameraSizes.Size::class.java), CameraSizes.Size(720, 1280))

        assertNull("a screen with no preview grew one", field<SurfaceView?>(activity, "previewView"))
    }

    @Test
    fun aPreviewIsNotStartedWithoutAPreview() {
        val activity = withoutPreview()

        call(activity, "startPreview", arrayOf(CameraDevice::class.java), mock(CameraDevice::class.java))

        assertNull("a screen with no preview opened a session", field<Any?>(activity, "session"))
    }

    @Test
    fun aSessionThatIsReadyDoesNothingWithoutAPreview() {
        val activity = withoutPreview()

        activity.recordSessionEvents(Surface(android.graphics.SurfaceTexture(0)), false)
            .onReady(FakeHandle())

        assertNull("a screen with no preview kept a session", field<Any?>(activity, "session"))
    }

    @Test
    fun aRecordingIsNotStartedWithoutAPreview() {
        val activity = withoutPreview()

        call(activity, "startRecording", arrayOf<Class<*>>())

        assertFalse("a screen with no preview started recording",
            field<Boolean>(activity, "recording"))
    }

    @Test
    fun aResumeDoesNothingWithoutAPreview() {
        val activity = withoutPreview()

        call(activity, "onResume", arrayOf<Class<*>>())

        assertNull("a screen with no preview opened a camera", field<Any?>(activity, "camera"))
    }
}
