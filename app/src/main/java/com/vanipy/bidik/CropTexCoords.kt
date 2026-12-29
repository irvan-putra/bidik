package com.vanipy.bidik

/**
 * Which rows of the camera's picture the crop shows, kept where a JVM test can prove it.
 *
 * CaptureEngine needs a GL surface and a camera texture, so it is measured on a device and only
 * there - but this is arithmetic on the texture matrix the camera reports, and the crop is a thing
 * people turn on and off. It lives here so a unit test proves the two ends of the picture in
 * seconds, including the case that has to change nothing at all.
 */
import java.nio.FloatBuffer

internal fun cropTexCoords(
    cropTopPx: Int,
    cropBottomPx: Int,
    height: Int,
    a: Float,
    b: Float
): FloatArray? {
    if (cropTopPx == 0 && cropBottomPx == 0) return null
    if (a == 0f) return null
    val s0 = cropTopPx.toFloat() / height
    val s1 = 1f - cropBottomPx.toFloat() / height
    return floatArrayOf((s1 - b) / a, (s0 - b) / a)
}

/**
 * Puts the two edges into the quad's texture coordinates: the first edge on both bottom vertices,
 * the second on both top ones. The u values are left alone, because the crop moves rows and never
 * columns.
 *
 * This is here rather than in the caller for one reason: the pair being right does not prove the
 * quad got it in the right places, and that mapping is the part a wrong edit would break silently.
 */
internal fun writeCropTexCoords(texCoords: FloatBuffer, coords: FloatArray) {
    texCoords.put(1, coords[0])
    texCoords.put(3, coords[0])
    texCoords.put(5, coords[1])
    texCoords.put(7, coords[1])
}
