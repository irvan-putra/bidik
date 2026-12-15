package com.vanipy.bidik

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The rotation the saved clip needs, from the camera's own numbers.
 *
 * Two device results pin this, both from the same Galaxy A24:
 *  - 0.1.18 recorded upright in portrait with the front camera, where the
 *    hint was the sensor angle alone (device angle 0).
 *  - 0.1.19 subtracted the device angle for the front camera as well, and
 *    the wide clip came out exactly 180 degrees off.
 *
 * The only rule that satisfies both is: add for the front camera, subtract
 * for the back one. The front cases below fail against 0.1.19's arithmetic.
 */
class TeleprompterOrientationTest {

    private fun hint(sensor: Int, device: Int, front: Boolean) =
        TeleprompterScript.orientationHintDegrees(sensor, device, front)

    @Test
    fun frontCameraUprightInPortrait() {
        assertEquals(90, hint(90, 0, true))
        assertEquals(270, hint(270, 0, true))
    }

    @Test
    fun frontCameraHeldWideOneWay() {
        // 0.1.19 returned 0 here, which is the 180-degree error he saw.
        assertEquals(180, hint(90, 90, true))
        assertEquals(0, hint(270, 90, true))
    }

    @Test
    fun frontCameraHeldWideTheOtherWay() {
        // 0.1.19 returned 180 here, again 180 degrees off.
        assertEquals(0, hint(90, 270, true))
        assertEquals(180, hint(270, 270, true))
    }

    @Test
    fun frontCameraUpsideDown() {
        assertEquals(270, hint(90, 180, true))
    }

    @Test
    fun backCameraUprightInPortrait() {
        assertEquals(90, hint(90, 0, false))
    }

    @Test
    fun backCameraHeldWideOneWay() {
        assertEquals(0, hint(90, 90, false))
    }

    @Test
    fun backCameraHeldWideTheOtherWay() {
        assertEquals(180, hint(90, 270, false))
    }

    @Test
    fun theTwoCamerasDoNotShareASign() {
        // Same sensor angle, same phone angle, opposite answers: this is the
        // asymmetry 0.1.19 flattened into one rule.
        assertEquals(
            (hint(90, 90, true) + 180) % 360,
            hint(90, 90, false)
        )
    }

    @Test
    fun everyResultIsAQuarterTurn() {
        for (front in listOf(true, false)) {
            for (sensor in listOf(0, 90, 180, 270)) {
                for (device in listOf(0, 90, 180, 270)) {
                    val value = hint(sensor, device, front)
                    assertEquals(
                        "front=$front sensor=$sensor device=$device",
                        0, value % 90
                    )
                }
            }
        }
    }
}
