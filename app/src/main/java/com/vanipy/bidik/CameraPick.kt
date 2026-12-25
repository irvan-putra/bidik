package com.vanipy.bidik

import android.hardware.camera2.CameraCharacteristics

/**
 * Which camera the teleprompter opens: the front one if the phone has it,
 * the back one if it does not, and nothing if it reports neither.
 *
 * It was four lines inside the screen's `openCamera`, mixed in with reading
 * the manager and setting fields, so the only way to ask it a question was to
 * have a phone with cameras. The screen still reads the manager; the choice is
 * here, and [facing] is how it asks a camera which way it looks.
 */
object CameraPick {

    /** The camera to open, and whether it is the front one. */
    class Choice(val id: String?, val front: Boolean)

    fun choose(ids: List<String>, facing: (String) -> Int?): Choice {
        val front = ids.firstOrNull { facing(it) == CameraCharacteristics.LENS_FACING_FRONT }
        if (front != null) return Choice(front, true)
        val back = ids.firstOrNull { facing(it) == CameraCharacteristics.LENS_FACING_BACK }
        return Choice(back, false)
    }
}
