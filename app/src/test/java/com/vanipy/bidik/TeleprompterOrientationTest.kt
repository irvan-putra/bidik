package com.vanipy.bidik

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The rotation the saved clip needs. 0.1.18 added the device angle for the
 * front camera instead of subtracting it, which is right while the phone is
 * upright and 180 degrees wrong once it is turned to record a wide clip -
 * the wide clip would play upside down.
 */
class TeleprompterOrientationTest {

    @Test
    fun anUprightPhoneWithItsUsualSensorNeedsNinety() {
        assertEquals(90, TeleprompterScript.orientationHintDegrees(90, 0))
    }

    @Test
    fun aWideClipHeldOnItsSideNeedsNoRotation() {
        assertEquals(0, TeleprompterScript.orientationHintDegrees(90, 90))
    }

    @Test
    fun theOtherLandscapeSideNeedsHalfATurn() {
        assertEquals(180, TeleprompterScript.orientationHintDegrees(90, 270))
    }

    @Test
    fun anUpsideDownPhoneNeedsTheOppositeQuarterTurn() {
        // 90 - 180 is -90, which is the same quarter turn as 270.
        assertEquals(270, TeleprompterScript.orientationHintDegrees(90, 180))
    }

    @Test
    fun aSensorMountedAtZeroFollowsThePhone() {
        assertEquals(0, TeleprompterScript.orientationHintDegrees(0, 0))
        assertEquals(270, TeleprompterScript.orientationHintDegrees(0, 90))
    }

    @Test
    fun theResultIsAlwaysAQuarterTurn() {
        for (sensor in listOf(0, 90, 180, 270)) {
            for (device in listOf(0, 90, 180, 270)) {
                val hint = TeleprompterScript.orientationHintDegrees(sensor, device)
                assertEquals("sensor=$sensor device=$device", 0, hint % 90)
            }
        }
    }
}
