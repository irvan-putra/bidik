package com.vanipy.bidik

import android.app.Application
import android.hardware.camera2.CameraCharacteristics
import android.util.Size
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowCameraCharacteristics
import org.robolectric.shadows.StreamConfigurationMapBuilder

/**
 * The camera that reports its sizes.
 *
 * The screen reads the camera's own list of preview sizes and picks one, and a
 * JVM's camera reports none unless a test gives it a list. This is the arm that
 * turns that list into the screen's own size type, so the screen comes up with
 * the size the camera actually offers instead of its fallback.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TeleprompterCameraSizesTest {

    private fun app(): Application = ApplicationProvider.getApplicationContext()

    private fun <T> field(activity: TeleprompterActivity, name: String): T {
        val f = TeleprompterActivity::class.java.getDeclaredField(name)
        f.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        return f.get(activity) as T
    }

    @Test
    fun theSizeTheCameraOffersIsTheOneTheScreenUses() {
        val manager = app().getSystemService(android.content.Context.CAMERA_SERVICE)
            as android.hardware.camera2.CameraManager
        val chars = ShadowCameraCharacteristics.newCameraCharacteristics()
        val shadow = org.robolectric.shadow.api.Shadow
            .extract<ShadowCameraCharacteristics>(chars)
        shadow.set(CameraCharacteristics.SENSOR_ORIENTATION, 90)
        shadow.set(CameraCharacteristics.LENS_FACING, CameraCharacteristics.LENS_FACING_FRONT)
        shadow.set(
            CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP,
            StreamConfigurationMapBuilder.newBuilder()
                .addOutputSize(Size(1280, 720))
                .addOutputSize(Size(1920, 1080))
                .build()
        )
        shadowOf(manager).addCamera("0", chars)
        shadowOf(app()).grantPermissions(android.Manifest.permission.CAMERA)

        val activity = Robolectric.buildActivity(TeleprompterActivity::class.java).setup().get()
        val open = TeleprompterActivity::class.java.getDeclaredMethod("openCamera")
        open.isAccessible = true
        open.invoke(activity)

        val chosen = field<CameraSizes.Size?>(activity, "chosen")
        // Whatever the screen's own rule picks from that list, it must be one of
        // the sizes the camera offered, not its fallback.
        val offered = listOf(CameraSizes.Size(1280, 720), CameraSizes.Size(1920, 1080))
        val expected = CameraSizes.choose(offered)
        assertEquals("the screen did not use the size the camera offered",
            "${expected?.width}x${expected?.height}", "${chosen?.width}x${chosen?.height}")
    }
}
