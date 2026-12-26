package com.vanipy.bidik

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The picture inside its box: no stretching, and the file's own rotation
 * turning it upright.
 *
 * This used to be arithmetic buried in a view method, which meant a phone, a
 * player and a surface were needed to check that a ninety degree rotation was
 * handled. A landscape recording in a portrait box, a portrait one in a
 * landscape box, and a rotated file are three numbers each.
 */
class DubVideoFitTest {

    @Test
    fun aLandscapeVideoInAPortraitBoxIsShrunkOnItsHeight() {
        val fit = DubVideoFit.fit(videoW = 1920, videoH = 1080, viewW = 1080, viewH = 1920, rotationDegrees = 0)
        assertTrue("a landscape video must fit a portrait box: $fit", fit != null)
        assertEquals("the width fills the box", 1f, fit!!.scaleX, 0.0001f)
        // The box's own aspect over the video's: 0.5625 / 1.7778.
        assertEquals("the height is shrunk to keep the shape", 0.31640625f, fit.scaleY, 0.0001f)
        assertEquals("nothing turns", 0, fit.rotationDegrees)
    }

    @Test
    fun aPortraitVideoInALandscapeBoxIsShrunkOnItsWidth() {
        val fit = DubVideoFit.fit(videoW = 1080, videoH = 1920, viewW = 1920, viewH = 1080, rotationDegrees = 0)
        assertEquals("the height fills the box", 1f, fit!!.scaleY, 0.0001f)
        assertEquals("the width is shrunk to keep the shape", 0.31640625f, fit.scaleX, 0.0001f)
    }

    @Test
    fun aVideoThatAlreadyMatchesTheBoxIsNotScaledAtAll() {
        val fit = DubVideoFit.fit(videoW = 1080, videoH = 1920, viewW = 1080, viewH = 1920, rotationDegrees = 0)
        assertEquals(1f, fit!!.scaleX, 0.0001f)
        assertEquals(1f, fit.scaleY, 0.0001f)
    }

    @Test
    fun aQuarterTurnIsFittedByItsTurnedShapeNotItsStoredShape() {
        // The same file, stored 1920x1080, turned upright by its own metadata:
        // the shape that has to fit a portrait box is 1080x1920, which is the
        // box exactly, so nothing is scaled and the turn is carried for the
        // screen to apply. Fitting the stored shape instead would have shrunk
        // it to a third of the box.
        val fit = DubVideoFit.fit(videoW = 1920, videoH = 1080, viewW = 1080, viewH = 1920, rotationDegrees = 90)
        assertEquals("a turned video fills the width", 1f, fit!!.scaleX, 0.0001f)
        assertEquals("a turned video fills the height", 1f, fit.scaleY, 0.0001f)
        assertEquals("the turn is carried to the screen", 90, fit.rotationDegrees)
    }

    @Test
    fun aHalfTurnFitsLikeNoTurnButKeepsTheTurn() {
        val fit = DubVideoFit.fit(videoW = 1920, videoH = 1080, viewW = 1080, viewH = 1920, rotationDegrees = 180)
        assertEquals(1f, fit!!.scaleX, 0.0001f)
        assertEquals(0.31640625f, fit.scaleY, 0.0001f)
        assertEquals("the half turn is still carried", 180, fit.rotationDegrees)
    }

    @Test
    fun aThreeQuarterTurnFitsLikeAQuarterTurn() {
        // 270 asks the same shape question as 90 - the stored width becomes
        // the drawn height - but the screen still has to be told which way to
        // turn, or a clip recorded the other way up comes out upside down.
        val quarter = DubVideoFit.fit(1920, 1080, 1080, 1920, rotationDegrees = 90)!!
        val threeQuarters = DubVideoFit.fit(1920, 1080, 1080, 1920, rotationDegrees = 270)!!
        assertEquals("same shape, same width scale", quarter.scaleX, threeQuarters.scaleX, 0.0001f)
        assertEquals("same shape, same height scale", quarter.scaleY, threeQuarters.scaleY, 0.0001f)
        assertEquals("the turn carried is the one the file asked for", 270, threeQuarters.rotationDegrees)
    }

    @Test
    fun aTurnedPortraitClipFillsALandscapeBox() {
        // Stored 1080x1920 and turned a quarter: the shape that has to fit the
        // 1920x1080 box is 1920x1080, which is the box exactly. Fitting the
        // stored shape instead would have shrunk it to a third of the width.
        val fit = DubVideoFit.fit(1080, 1920, 1920, 1080, rotationDegrees = 270)!!
        assertEquals(1f, fit.scaleX, 0.0001f)
        assertEquals(1f, fit.scaleY, 0.0001f)
    }

    /** Every rotation a file can report, through the same box. */
    @Test
    fun everyRotationIsAnswered() {
        listOf(0, 90, 180, 270).forEach { degrees ->
            val fit = DubVideoFit.fit(1920, 1080, 1080, 1920, degrees)
            assertNotNull("rotation $degrees produced no fit", fit)
            assertEquals("rotation $degrees was not carried", degrees, fit!!.rotationDegrees)
        }
    }

    @Test
    fun nothingToFitIsNotAFit() {
        assertNull("a player that has not reported a frame", DubVideoFit.fit(0, 0, 1080, 1920, 0))
        assertNull("a box that has not been laid out", DubVideoFit.fit(1920, 1080, 0, 0, 0))
        assertNull("a negative size", DubVideoFit.fit(-1, 1080, 1080, 1920, 0))
        // One side missing at a time, so each half of the guard is checked on
        // its own rather than only the case where both are zero.
        assertNull("a video with no height", DubVideoFit.fit(1920, 0, 1080, 1920, 0))
        assertNull("a box with no width", DubVideoFit.fit(1920, 1080, 0, 1920, 0))
    }
}
