package com.vanipy.bidik

import android.Manifest
import android.app.Application
import android.content.Context
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.params.StreamConfigurationMap
import android.os.HandlerThread
import android.os.Looper
import android.util.SparseIntArray
import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowCameraCharacteristics

/**
 * A camera whose stream configuration lists no size for a SurfaceTexture at
 * all: the map is there, the entry is not. The screen has to fall back to its
 * own preview size rather than go without one, because the preview is the one
 * thing on this screen that cannot be missing when a take starts.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TeleprompterNoStreamSizesTest {

    private fun app(): Application = ApplicationProvider.getApplicationContext()

    private fun <T> field(activity: TeleprompterActivity, name: String): T {
        val f = TeleprompterActivity::class.java.getDeclaredField(name)
        f.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        return f.get(activity) as T
    }

    /** A configuration map that knows no sizes for a SurfaceTexture. */
    private fun mapWithoutTextureSizes(): StreamConfigurationMap {
        val map = Shadow.newInstanceOf(StreamConfigurationMap::class.java)
        // Every format table empty: the map exists, the texture entry does not.
        StreamConfigurationMap::class.java.declaredFields
            .filter { it.type == SparseIntArray::class.java }
            .forEach {
                it.isAccessible = true
                it.set(map, SparseIntArray())
            }
        return map
    }

    @Test
    fun aCameraWithNoTextureSizesFallsBackToThePreviewSize() {
        shadowOf(app()).grantPermissions(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)
        val map = mapWithoutTextureSizes()
        assertNull("the map was expected to know no texture size",
            map.getOutputSizes(SurfaceTexture::class.java))

        val manager = app().getSystemService(Context.CAMERA_SERVICE) as CameraManager
        val chars = ShadowCameraCharacteristics.newCameraCharacteristics()
        val shadowChars = Shadow.extract<ShadowCameraCharacteristics>(chars)
        shadowChars.set(CameraCharacteristics.SENSOR_ORIENTATION, 90)
        shadowChars.set(CameraCharacteristics.LENS_FACING, CameraCharacteristics.LENS_FACING_BACK)
        shadowChars.set(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP, map)
        shadowOf(manager).addCamera("0", chars)

        val activity = Robolectric.buildActivity(TeleprompterActivity::class.java).setup().get()
        val preview = field<SurfaceView>(activity, "previewView")
        val holder: SurfaceHolder = preview.holder
        shadowOf(preview).fakeSurfaceHolder.callbacks.first().surfaceCreated(holder)
        shadowOf(Looper.getMainLooper()).idle()
        field<HandlerThread?>(activity, "cameraThread")?.let { shadowOf(it.looper).idle() }

        assertNotNull("the camera never opened", field<CameraDevice?>(activity, "camera"))
        val chosen = field<CameraSizes.Size>(activity, "chosen")
        assertEquals("a camera with no preview size left the screen without one", 720, chosen.width)
        assertEquals("a camera with no preview size left the screen without one", 1280, chosen.height)
    }
}
