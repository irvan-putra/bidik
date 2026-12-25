package com.vanipy.bidik

import android.hardware.camera2.CameraCharacteristics
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Which camera the teleprompter opens.
 *
 * The screen is the front camera on purpose - the script is read from a phone
 * held at arm's length - so the choice matters when a phone reports both, and
 * it has to fall back rather than show a blank preview when one is missing.
 */
class CameraPickTest {

    private fun choose(vararg cameras: Pair<String, Int>) = CameraPick.choose(cameras.map { it.first }) { id ->
        cameras.first { it.first == id }.second
    }

    @Test
    fun theFrontCameraWinsWhenThePhoneHasOne() {
        val choice = choose("0" to CameraCharacteristics.LENS_FACING_BACK, "1" to CameraCharacteristics.LENS_FACING_FRONT)
        assertEquals("the front camera is the one to open", "1", choice.id)
        assertTrue("and the screen knows it is facing him", choice.front)
    }

    @Test
    fun theBackCameraIsUsedWhenThereIsNoFrontOne() {
        val choice = choose("0" to CameraCharacteristics.LENS_FACING_BACK)
        assertEquals("the only camera is the back one", "0", choice.id)
        assertFalse("and the screen knows it is not facing him", choice.front)
    }

    @Test
    fun aPhoneThatReportsNoUsableCameraChoosesNothing() {
        val choice = choose("0" to CameraCharacteristics.LENS_FACING_EXTERNAL)
        assertNull("an external camera is neither front nor back", choice.id)
        assertFalse(choice.front)
    }

    @Test
    fun aPhoneWithNoCamerasAtAllChoosesNothing() {
        val choice = CameraPick.choose(emptyList()) { null }
        assertNull("nothing to open", choice.id)
        assertFalse(choice.front)
    }
}
