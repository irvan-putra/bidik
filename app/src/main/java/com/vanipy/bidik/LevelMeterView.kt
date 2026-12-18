package com.vanipy.bidik

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.view.View

/**
 * The level bar: a fill that moves with the input, a marker that stays where
 * the loudest moment put it for a moment, and a line of words underneath.
 *
 * Drawn by hand rather than assembled from views so the bar, the marker and
 * the words share one height and read as one control on a phone held at
 * arm's length. The colours are the three states that matter: nothing, usable,
 * too loud.
 */
internal class LevelMeterView(context: Context) : View(context) {

    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x33FFFFFF }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val peakPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        strokeWidth = dp(2f)
    }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xCCFFFFFF.toInt()
        textSize = dp(12f)
    }
    private val trackRect = RectF()

    private var state = LevelMeter.checking()

    /** The current reading, for tests. */
    internal fun reading(): LevelMeter.Reading = state.reading

    internal fun labelText(): String = state.label

    internal fun levelPercent(): Int = state.levelPercent

    internal fun peakPercent(): Int = state.peakPercent

    internal fun show(newState: LevelMeter.State) {
        state = newState
        fillPaint.color = when (newState.reading) {
            LevelMeter.Reading.CHECKING -> 0x00000000
            LevelMeter.Reading.SILENT -> 0x66FF5252.toInt()
            LevelMeter.Reading.TOO_QUIET -> 0xCCFFB300.toInt()
            LevelMeter.Reading.QUIET -> 0xCC8BC34A.toInt()
            LevelMeter.Reading.GOOD -> 0xFF4CAF50.toInt()
            LevelMeter.Reading.TOO_LOUD -> 0xFFFF7043.toInt()
        }
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        val height = (dp(34f)).toInt()
        setMeasuredDimension(width, resolveSize(height, heightMeasureSpec))
    }

    override fun onDraw(canvas: Canvas) {
        val labelHeight = labelPaint.textSize + dp(4f)
        val barHeight = dp(12f)
        val barTop = dp(2f)
        trackRect.set(0f, barTop, width.toFloat(), barTop + barHeight)

        canvas.drawRoundRect(trackRect, barHeight / 2f, barHeight / 2f, trackPaint)

        val fillWidth = trackRect.width() * state.levelPercent / 100f
        if (fillWidth > 0f) {
            canvas.drawRoundRect(
                RectF(0f, barTop, fillWidth, barTop + barHeight),
                barHeight / 2f, barHeight / 2f, fillPaint
            )
        }

        if (state.peakPercent > 0) {
            val x = trackRect.width() * state.peakPercent / 100f
            canvas.drawLine(x, barTop - dp(2f), x, barTop + barHeight + dp(2f), peakPaint)
        }

        canvas.drawText(state.label, 0f, barTop + barHeight + labelHeight, labelPaint)
    }

    private fun dp(value: Float): Float = value * resources.displayMetrics.density
}
