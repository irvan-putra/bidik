package com.vanipy.bidik

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The crop's texture coordinates, proved without a device.
 *
 * The matrix the camera reports maps the picture's rows into texture space; the crop asks for two
 * of them, the bottom edge and the top edge, and the shader draws the quad between. A host has no
 * camera to report a matrix, so this arithmetic was measured by nothing before.
 */
class CropTexCoordsTest {

    @Test
    fun noCropAsksForNothing() {
        assertNull("a take with no crop tried to move the picture",
            cropTexCoords(cropTopPx = 0, cropBottomPx = 0, height = 100, a = 1f, b = 0f))
    }

    @Test
    fun aCropThatOnlyTakesFromTheBottomStillAsksForTheEdges() {
        // Nothing off the top and twenty off the bottom: the top edge is the picture's own first row.
        val coords = cropTexCoords(cropTopPx = 0, cropBottomPx = 20, height = 100, a = 1f, b = 0f)

        assertArrayEquals(floatArrayOf(0.8f, 0f), coords!!, 0.0001f)
    }

    @Test
    fun aMatrixThatCannotBeDividedIntoAsksForNothing() {
        assertNull("a zero scale was divided into",
            cropTexCoords(cropTopPx = 10, cropBottomPx = 0, height = 100, a = 0f, b = 0f))
    }

    @Test
    fun theCropKeepsTheRowsBetweenItsTwoEdges() {
        // Ten rows off the top and twenty off the bottom of a hundred: 0.1 to 0.8 of the picture.
        val coords = cropTexCoords(cropTopPx = 10, cropBottomPx = 20, height = 100, a = 1f, b = 0f)

        assertArrayEquals(floatArrayOf(0.8f, 0.1f), coords!!, 0.0001f)
    }

    @Test
    fun theCamerasOwnOffsetIsUndoneBeforeTheEdgesAreUsed() {
        // The camera reports a half-picture offset with double the scale; both edges come back out
        // of texture space before they are used.
        val coords = cropTexCoords(cropTopPx = 10, cropBottomPx = 20, height = 100, a = 2f, b = 0.5f)

        assertArrayEquals(floatArrayOf(0.15f, -0.2f), coords!!, 0.0001f)
    }
}
