package com.vanipy.bidik

import android.app.Application
import android.hardware.camera2.CameraCharacteristics
import android.util.Size
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowCameraCharacteristics
import org.robolectric.shadows.StreamConfigurationMapBuilder

/**
 * Which camera the teleprompter screen picks, and what it reads off it.
 *
 * It prefers a front-facing camera - the one pointed at the person reading -
 * and falls back to a back-facing one. From whichever it picks it reads the
 * sensor orientation and the sizes the camera offers, with a fallback for a
 * camera that reports no orientation at all. Every test so far gave it a front
 * camera with an orientation, so the fallback, the back-facing arm and the
 * phone-with-no-camera answer had never run.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TeleprompterCameraChoiceTest {

    private fun app(): Application = ApplicationProvider.getApplicationContext()

    private fun <T> field(activity: TeleprompterActivity, name: String): T {
        val f = TeleprompterActivity::class.java.getDeclaredField(name)
        f.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        return f.get(activity) as T
    }

    private fun addCamera(
        id: String,
        facing: Int,
        orientation: Int? = null,
        sizes: List<Size> = listOf(Size(1280, 720), Size(1920, 1080))
    ) {
        val manager = app().getSystemService(android.content.Context.CAMERA_SERVICE)
            as android.hardware.camera2.CameraManager
        val chars = ShadowCameraCharacteristics.newCameraCharacteristics()
        val shadow = org.robolectric.shadow.api.Shadow
            .extract<ShadowCameraCharacteristics>(chars)
        shadow.set(CameraCharacteristics.LENS_FACING, facing)
        if (orientation != null) shadow.set(CameraCharacteristics.SENSOR_ORIENTATION, orientation)
        val builder = StreamConfigurationMapBuilder.newBuilder()
        for (size in sizes) builder.addOutputSize(size)
        shadow.set(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP, builder.build())
        shadowOf(manager).addCamera(id, chars)
    }

    private fun open(activity: TeleprompterActivity) {
        val open = TeleprompterActivity::class.java.getDeclaredMethod("openCamera")
        open.isAccessible = true
        open.invoke(activity)
    }

    @Test
    fun aPhoneWithOnlyABackCameraUsesItAndReadsItsSizes() {
        addCamera("0", CameraCharacteristics.LENS_FACING_BACK, orientation = 270)
        shadowOf(app()).grantPermissions(android.Manifest.permission.CAMERA)
        val activity = Robolectric.buildActivity(TeleprompterActivity::class.java).setup().get()

        open(activity)

        assertEquals(
            "a back-facing camera must not be treated as the front one",
            false, field<Boolean>(activity, "frontFacing")
        )
        assertEquals("the sensor orientation was not read", 270, field<Int>(activity, "sensorOrientation"))
        val chosen = field<CameraSizes.Size?>(activity, "chosen")
        assertNotNull("no size was chosen from the camera's own list", chosen)
    }

    @Test
    fun aCameraThatReportsNoOrientationFallsBackToNinety() {
        addCamera("0", CameraCharacteristics.LENS_FACING_FRONT, orientation = null)
        shadowOf(app()).grantPermissions(android.Manifest.permission.CAMERA)
        val activity = Robolectric.buildActivity(TeleprompterActivity::class.java).setup().get()

        open(activity)

        assertEquals(
            "a camera with no orientation must fall back to 90",
            90, field<Int>(activity, "sensorOrientation")
        )
    }

    @Test
    fun aPhoneThatReportsNoCameraSaysSo() {
        shadowOf(app()).grantPermissions(android.Manifest.permission.CAMERA)
        val activity = Robolectric.buildActivity(TeleprompterActivity::class.java).setup().get()
        activity.cameraIds = { emptyArray() }

        open(activity)

        val status: TextView = field(activity, "statusLine")
        assertTrue(
            "a phone with no camera must say so: ${status.text}",
            status.text.toString().contains("no camera")
        )
    }

    /** The camera arrives on the camera thread, so wait for it there. */
    private fun awaitCamera(activity: TeleprompterActivity): Any? {
        repeat(100) {
            val camera = field<Any?>(activity, "camera")
            if (camera != null) return camera
            Thread.sleep(20)
        }
        return field<Any?>(activity, "camera")
    }

    @Test
    fun aSecondOpenKeepsTheCameraItAlreadyHas() {
        addCamera("0", CameraCharacteristics.LENS_FACING_FRONT, orientation = 90)
        shadowOf(app()).grantPermissions(android.Manifest.permission.CAMERA)
        val activity = Robolectric.buildActivity(TeleprompterActivity::class.java).setup().get()

        open(activity)
        val first = awaitCamera(activity)
        assertNotNull("the first open produced no camera", first)

        open(activity)

        assertSame("a second open must keep the camera it already has",
            first, field<Any?>(activity, "camera"))
    }

    @Test
    fun openingTheCameraWithoutTheGrantSaysWhatItNeeds() {
        // No grant: it says what it needs instead of opening the camera.
        val activity = Robolectric.buildActivity(TeleprompterActivity::class.java).setup().get()

        open(activity)

        val status: TextView = field(activity, "statusLine")
        assertTrue("a screen without the grant must say what it needs: ${status.text}",
            status.text.toString().contains("needs the camera"))
    }
}
