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
        // Two plain loops rather than two firstOrNull calls: the same
        // preference and the same number of questions to the phone - the back
        // cameras are only asked about when no front one answered - and each
        // answer is a line of its own, which is what the gate can see.
        for (id in ids) {
            if (facing(id) == CameraCharacteristics.LENS_FACING_FRONT) return Choice(id, true)
        }
        for (id in ids) {
            if (facing(id) == CameraCharacteristics.LENS_FACING_BACK) return Choice(id, false)
        }
        return Choice(null, false)
    }
}
