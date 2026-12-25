package com.vanipy.bidik

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * What a touch on the script block means: a tap, or a drag and where it goes.
 *
 * The slop is the system's, and the latch is the part that matters - a gesture
 * that has become a drag must stay one until the finger lifts, or the release
 * fires a tap and starts a clip the moment he stops moving the block.
 */
class OverlayDragTest {

    private fun move(x: Float, y: Float, alreadyDragged: Boolean = false) =
        OverlayDrag.move(
            startX = 100f,
            startY = 200f,
            baseX = 40,
            baseY = 60,
            x = x,
            y = y,
            slop = 8,
            alreadyDragged = alreadyDragged
        )

    @Test
    fun aTouchThatStaysInsideTheSlopIsStillATap() {
        val m = move(104f, 203f)
        assertFalse("five pixels is a tap, not a drag", m.dragged)
    }

    @Test
    fun aTouchThatPassesTheSlopIsADragAndCarriesTheBlock() {
        val m = move(160f, 260f)
        assertTrue("sixty pixels is a drag", m.dragged)
        assertEquals("the block follows the finger from where it started", 100, m.offsetX)
        assertEquals("on both axes", 120, m.offsetY)
    }

    @Test
    fun aDragStaysADragWhenTheFingerComesBack() {
        val back = move(101f, 201f, alreadyDragged = true)
        assertTrue("a gesture that became a drag does not become a tap again", back.dragged)
    }
}
