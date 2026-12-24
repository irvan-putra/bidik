package com.vanipy.bidik

/**
 * Where the picture sits inside the box it is drawn in.
 *
 * A TextureView draws the decoded frame as it is, so fitting it is the screen's
 * job: the video goes inside the box without stretching, and the file's own
 * rotation turns it upright. Both of those are arithmetic on four numbers, and
 * keeping them here rather than in the view means a rotation of ninety degrees
 * can be checked without a phone, a player or a surface.
 */
internal object DubVideoFit {

    /** The scale the picture is drawn at, and the turn applied after it. */
    data class Fit(val scaleX: Float, val scaleY: Float, val rotationDegrees: Int)

    /**
     * Fits [videoW] x [videoH] inside [viewW] x [viewH].
     *
     * Returns null when either side has no size yet: a box that has not been
     * laid out, or a player that has not reported a frame, has nothing to fit.
     */
    fun fit(videoW: Int, videoH: Int, viewW: Int, viewH: Int, rotationDegrees: Int): Fit? {
        if (videoW <= 0 || videoH <= 0 || viewW <= 0 || viewH <= 0) return null
        val turned = rotationDegrees == 90 || rotationDegrees == 270
        val contentW = if (turned) videoH else videoW
        val contentH = if (turned) videoW else videoH
        val viewAspect = viewW.toFloat() / viewH
        val contentAspect = contentW.toFloat() / contentH
        return if (contentAspect > viewAspect) {
            Fit(1f, viewAspect / contentAspect, rotationDegrees)
        } else {
            Fit(contentAspect / viewAspect, 1f, rotationDegrees)
        }
    }
}
