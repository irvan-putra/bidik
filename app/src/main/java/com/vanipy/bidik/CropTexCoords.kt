package com.vanipy.bidik

/**
 * Which rows of the camera's picture the crop shows, kept where a JVM test can prove it.
 *
 * CaptureEngine needs a GL surface and a camera texture, so it is measured on a device and only
 * there - but this is arithmetic on the texture matrix the camera reports, and the crop is a thing
 * people turn on and off. It lives here so a unit test proves the two ends of the picture in
 * seconds, including the case that has to change nothing at all.
 */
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
