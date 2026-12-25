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
    private val WIDTH_PERCENTS = intArrayOf(100, 60, 40)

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
     * how tall the numeral is. On his phone, with the script block dragged to
     * the bottom, that put most of a 96sp numeral below the screen edge - and
     * a white numeral on a bright ceiling is easy to miss even when it is on
     * screen. So: sit it in the upper-middle of the picture, at the left,
     * always wholly on screen, and never taller than a fifth of the screen.
     */
    fun countdownTop(
        freeTop: Int,
        freeBottom: Int,
        numeralHeight: Int,
        screenHeight: Int,
        margin: Int
    ): Int {
        val span = (freeBottom - freeTop).coerceAtLeast(1)
        val wanted = freeTop + (span * 0.38f).toInt() - numeralHeight / 2
        val last = (screenHeight - margin - numeralHeight).coerceAtLeast(margin)
        return wanted.coerceIn(margin, last)
    }

    /** Numeral size that always fits a fifth of the screen, in pixels. */
    fun countdownHeightPx(screenHeight: Int): Int = (screenHeight * 0.2f).toInt()

    /** The countdown numeral at full size; the ceiling is a fifth of the screen. */
    const val COUNTDOWN_TEXT_SP = 96f

    /**
     * The numeral's text size for a screen: the wanted size when it fits in a
     * fifth of the height, and a fifth of the height in sp when it does not.
     *
     * It lived in the screen until the screen's own logic was taken out of it.
     * Two answers, so the caller no longer has to hold the arithmetic.
     */
    fun countdownTextSp(screenHeightPx: Int, scaledDensity: Float): Float {
        val maxPx = countdownHeightPx(screenHeightPx)
        val wanted = COUNTDOWN_TEXT_SP * scaledDensity
        return if (wanted <= maxPx) COUNTDOWN_TEXT_SP else maxPx / scaledDensity
    }

    /** Where the script block and the countdown land on a given screen. */
    data class OverlayBox(
        val width: Int,
        val height: Int,
        val left: Int,
        val top: Int,
        val numeralTop: Int
    )

    /**
     * The whole overlay fit for one screen: the block's size and position and
     * the numeral's top, from the numbers the screen has.
     *
     * This was a dozen lines of arithmetic inside the teleprompter screen,
     * mixed in with the two view updates that consume it. The arithmetic is
     * here now, where the rest of the geometry already lived, and the screen
     * only applies the answer.
     */
    fun overlayBox(
        screenWidthPx: Int,
        screenHeightPx: Int,
        panelTopPx: Int,
        controlsHidden: Boolean,
        marginPx: Int,
        gapPx: Int,
        minBlockPx: Int,
        minFreeWidthPx: Int,
        widthPercent: Int,
        offsetX: Int,
        offsetY: Int
    ): OverlayBox {
        val panelLimit = if (panelTopPx > 0) panelTopPx else (screenHeightPx * 2 / 3)
        // The block's height follows the space above the panel, and stays the
        // same when the controls go away, so hiding them never resizes the
        // script under his hands.
        val baseH = (panelLimit - marginPx - gapPx).coerceAtLeast(minBlockPx)
        // How far down it may go: to just above the panel while the controls
        // show, and over the whole picture once they are hidden, which is
        // where the lens is when the phone is held low.
        val bottom = if (controlsHidden) screenHeightPx - marginPx else panelLimit
        val rangeH = (bottom - marginPx).coerceAtLeast(minBlockPx)
        val freeW = (screenWidthPx - 2 * marginPx).coerceAtLeast(minFreeWidthPx)
        val height = overlayHeight(baseH)
        val width = widthPx(freeW, widthPercent)
        val (x, y) = clampOffset(offsetX, offsetY, width, height, freeW, rangeH)
        val numeralHeight = countdownHeightPx(screenHeightPx)
        return OverlayBox(
            width = width,
            height = height,
            left = marginPx + x,
            top = marginPx + y,
            numeralTop = countdownTop(marginPx, bottom, numeralHeight, screenHeightPx, marginPx)
        )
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
