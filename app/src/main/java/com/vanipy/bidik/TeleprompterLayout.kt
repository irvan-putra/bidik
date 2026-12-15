package com.vanipy.bidik

/**
 * The arithmetic behind the script overlay: how tall it may be, where it may
 * sit, and how big its text goes.
 *
 * 0.1.20 put a fixed 46%-of-the-screen overlay over the preview, which in
 * landscape ran down over the control panel, so the big script copy was
 * drawn behind the text field and the status line. The overlay is now sized
 * from the space that is actually free above the panel, and everything that
 * can move is clamped into that space.
 */
object TeleprompterLayout {

    const val MIN_TEXT_SP = 10f
    const val MAX_TEXT_SP = 44f
    const val STEP_SP = 2f

    /** Text size after one A- or A+ press, kept inside the readable range. */
    fun stepTextSize(current: Float, up: Boolean): Float {
        val next = current + if (up) STEP_SP else -STEP_SP
        return next.coerceIn(MIN_TEXT_SP, MAX_TEXT_SP)
    }

    /** Widths the Width button cycles through, as a share of the free width. */
    val WIDTH_PERCENTS = intArrayOf(100, 60, 40)

    /** The next width share after [current]. */
    fun nextWidthPercent(current: Int): Int {
        val at = WIDTH_PERCENTS.indexOfFirst { it == current }
        if (at < 0) return WIDTH_PERCENTS[0]
        return WIDTH_PERCENTS[(at + 1) % WIDTH_PERCENTS.size]
    }

    /** Pixel width for a width share of [freeWidthPx]. */
    fun widthPx(freeWidthPx: Int, percent: Int): Int =
        (freeWidthPx * percent.coerceIn(10, 100) / 100).coerceAtLeast(1)

    /**
     * Where the countdown numeral goes, as a top offset.
     *
     * 0.1.23 clamped it to 56dp above the bottom of the range without asking
     * how tall the numeral is, so once the script block could sit at the
     * bottom of the picture the numerals were pushed below the screen and he
     * saw no countdown at all. This keeps the whole numeral on screen and out
     * of the script block's way: above it when there is room, otherwise
     * below, otherwise pinned inside the screen.
     */
    fun countdownTop(
        blockTop: Int,
        blockBottom: Int,
        numeralHeight: Int,
        screenHeight: Int,
        margin: Int
    ): Int {
        val above = blockTop - margin - numeralHeight
        if (above >= margin) return above
        val below = blockBottom + margin
        if (below + numeralHeight <= screenHeight - margin) return below
        val lastResort = screenHeight - margin - numeralHeight
        return margin.coerceAtMost(lastResort.coerceAtLeast(margin))
    }

    /** How tall the overlay may be inside [freeHeightPx]. */
    fun overlayHeight(freeHeightPx: Int, fraction: Float = 0.62f): Int =
        (freeHeightPx * fraction).toInt().coerceAtLeast(0)

    /**
     * Where the overlay may sit: [x],[y] pushed back inside a free area of
     * [freeW] x [freeH] that holds an overlay of [overlayW] x [overlayH].
     */
    fun clampOffset(
        x: Int, y: Int, overlayW: Int, overlayH: Int, freeW: Int, freeH: Int
    ): Pair<Int, Int> {
        val maxX = (freeW - overlayW).coerceAtLeast(0)
        val maxY = (freeH - overlayH).coerceAtLeast(0)
        return x.coerceIn(0, maxX) to y.coerceIn(0, maxY)
    }
}
