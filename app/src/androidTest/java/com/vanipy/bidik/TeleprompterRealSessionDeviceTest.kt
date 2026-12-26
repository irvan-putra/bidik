package com.vanipy.bidik

import android.Manifest
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.rule.GrantPermissionRule
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.Until
import org.junit.Assert.assertNotNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The one part of the session seam a JVM cannot run: the real callback.
 *
 * The screen asks for a capture session through its own [SessionEvents], and the
 * default implementation is what turns the camera's real
 * `CameraCaptureSession.StateCallback` into those events and wraps the
 * configured session in a [TeleprompterActivity.SessionHandle]. A JVM cannot
 * make a capture session, so that adapter is only ever exercised here.
 *
 * Written but not yet run: there is no emulator on the machine that wrote it, so
 * this is proven by the CI emulator job and by nothing else yet. What it asserts
 * is what a person sees: the screen comes up, the camera configures, and the
 * preview says it is ready.
 */
@RunWith(AndroidJUnit4::class)
class TeleprompterRealSessionDeviceTest {

    @get:Rule
    val permissions: GrantPermissionRule = GrantPermissionRule.grant(
        Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO
    )

    private val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())

    @Test
    fun theRealSessionConfiguresAndThePreviewSaysItIsReady() {
        ActivityScenario.launch(TeleprompterActivity::class.java).use {
            val ready = device.wait(
                Until.findObject(By.textStartsWith("ready - the clip stops itself at")),
                20_000
            )
            assertNotNull(
                "the real capture session never configured, so the adapter never ran",
                ready
            )
        }
    }
}
