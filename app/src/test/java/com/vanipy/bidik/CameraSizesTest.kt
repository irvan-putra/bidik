package com.vanipy.bidik

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The camera size choice: one stream size for preview and recording, the
 * one closest to 720p in 16:9. Sizes arrive as the phone lists them, in
 * the sensor's orientation, so 1280x720 is a 720x1280 portrait frame.
 */
class CameraSizesTest {

    private fun size(w: Int, h: Int) = CameraSizes.Size(w, h)

    @Test
    fun picksSevenTwentyInSixteenByNine() {
        val chosen = CameraSizes.choose(
            listOf(size(640, 480), size(1280, 720), size(1920, 1080), size(320, 240))
        )
        assertEquals("1280x720", chosen.toString())
    }

    @Test
    fun prefersTheSizeNearestSevenTwentyWhenThePhoneListsOddOnes() {
        // No 16:9 pair at all: the nearest short side wins, smallest file
        // on a tie.
        val chosen = CameraSizes.choose(listOf(size(640, 480), size(800, 600), size(1600, 1200)))
        assertEquals("800x600", chosen.toString())
    }

    @Test
    fun aPortraitPairIsRecognisedAsSixteenByNineEitherWayRound() {
        // Some phones list portrait pairs; the aspect test is symmetric.
        assertEquals("720x1280", CameraSizes.choose(listOf(size(720, 1280))).toString())
    }

    @Test
    fun noSizesMeansNoChoice() {
        assertNull(CameraSizes.choose(emptyList()))
    }

    @Test
    fun shortAndLongSidesIgnoreTheOrderThePhoneUses() {
        assertEquals(720, size(1280, 720).short)
        assertEquals(1280, size(1280, 720).long)
        assertEquals(720, size(720, 1280).short)
        // The pair itself is reported as the phone gave it: toString prints it
        // into the export, and a swapped pair would name a size the phone does
        // not have.
        assertEquals(1280, size(1280, 720).width)
        assertEquals(720, size(1280, 720).height)
        assertEquals("1280x720", size(1280, 720).toString())
    }

    @Test
    fun aTieOnTheShortSideTakesTheSmallerFile() {
        // Two sizes the same distance from 720p, neither of them 16:9, so the
        // choice falls back to the nearest short side and then to the smaller
        // long side: the same picture for a smaller file.
        val chosen = CameraSizes.choose(listOf(size(800, 600), size(720, 600)))
        assertEquals("720x600", chosen.toString())
    }
}
