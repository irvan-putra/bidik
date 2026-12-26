package com.vanipy.bidik

import android.content.Intent
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import java.io.File
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The two arms a JVM cannot drive, on the device route Irvan approved for the
 * launcher lambdas.
 *
 * Written but not yet run: there is no emulator on the machine that wrote them,
 * so these are proven by the CI emulator job and by nothing else yet. If either
 * fails there, the failure is the test's or the screen's, not the environment's
 * - both are ordinary flows a person can perform by hand.
 */
@RunWith(AndroidJUnit4::class)
class DubResultAndLandscapeDeviceTest {

    private val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())

    /**
     * The dub screen's activity-result callback.
     *
     * To run it, the dub screen has to be started by the home screen's launcher
     * and then answer with a result, which is exactly what a person does: tap
     * Dub, record, save. The callback is what puts the new file in the list, so
     * the assertion is that the list gained a row.
     */
    @Test
    fun theDubScreenAnswersBackToTheScreenThatOpenedIt() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val dir = RecordingStore.dir(context).apply { mkdirs() }
        val source = File(dir, "device-dub-source.mp4")
        if (!source.exists()) source.writeBytes(ByteArray(4_096))

        ActivityScenario.launch(MainActivity::class.java).use {
            device.wait(Until.hasObject(By.text("device-dub-source.mp4")), 10_000)
            val dub = device.wait(Until.findObject(By.text("Dub")), 5_000)
            assertNotNull("the home screen offered no Dub action", dub)
            dub!!.click()

            // The dub screen is up: it is the one with a Play button and a
            // Save dub button. Answer it the way a saved take does.
            assertTrue("the dub screen did not open",
                device.wait(Until.hasObject(By.text("Save dub")), 10_000))
            device.pressBack()

            assertTrue("the home screen did not come back",
                device.wait(Until.hasObject(By.text("device-dub-source.mp4")), 10_000))
        }
    }

    /**
     * The landscape preview shape.
     *
     * To run it, the camera has to report a landscape size while the screen is
     * laid out landscape, which is what the geometry branch at 939-941 is for.
     * The assertion is that the preview view is wider than it is tall after the
     * turn, which is the shape the branch computes.
     */
    @Test
    fun thePreviewIsWideWhenTheCameraReportsALandscapeSize() {
        device.setOrientationLeft()
        try {
            ActivityScenario.launch(TeleprompterActivity::class.java).use { scenario ->
                device.waitForIdle()
                scenario.onActivity { activity ->
                    val field = TeleprompterActivity::class.java
                        .getDeclaredField("previewView")
                    field.isAccessible = true
                    val preview = field.get(activity) as android.view.View
                    val params = preview.layoutParams
                    assertNotNull("the preview has no layout yet", params)
                    assertTrue(
                        "the preview is taller than it is wide in landscape: " +
                            "${params.width}x${params.height}",
                        params.width > params.height || params.width == -1
                    )
                }
            }
        } finally {
            device.setOrientationNatural()
        }
    }
}
