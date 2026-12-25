package com.vanipy.bidik

/**
 * What a touch on the script block means.
 *
 * A touch that travels further than the system's touch slop is a drag and only
 * moves the block; a touch that stays inside it is a tap and does what a tap on
 * the picture does. That is what stops a stray touch while positioning the
 * script from starting a clip.
 *
 * It lives here rather than in the teleprompter screen because it is the same
 * question in every frame of a gesture - where did the finger start, how far
 * has it gone, where does the block sit - and the screen had no way to ask it
 * without a finger on the glass.
 */
object OverlayDrag {

    /** What one move of a gesture means: still a tap, or a drag and its offset. */
    class Move(val dragged: Boolean, val offsetX: Int, val offsetY: Int)

    /**
     * [alreadyDragged] carries the latch: once a gesture has passed the slop it
     * stays a drag, even if the finger comes back near where it started. A
     * block that turned back into a tap mid-gesture would fire a tap on release
     * and start a clip the moment he stopped moving.
     */
    fun move(
        startX: Float,
        startY: Float,
        baseX: Int,
        baseY: Int,
        x: Float,
        y: Float,
        slop: Int,
        alreadyDragged: Boolean
    ): Move {
        val dx = x - startX
        val dy = y - startY
        val dragged = alreadyDragged || Math.hypot(dx.toDouble(), dy.toDouble()) > slop.toDouble()
        return Move(dragged, baseX + dx.toInt(), baseY + dy.toInt())
    }
}
