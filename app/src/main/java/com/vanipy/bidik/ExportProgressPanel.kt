package com.vanipy.bidik

import android.content.Context
import android.graphics.Typeface
import android.view.View
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView

/**
 * The progress block of the trim dialog: a headline with the pass and
 * percent, a determinate bar, then frames done, speed, time left and
 * time elapsed. Polls an [ExportProgress] on a timer while an export
 * runs, so the clock and the estimate keep moving between frames.
 */
class ExportProgressPanel(context: Context) : LinearLayout(context) {

    private val headline = TextView(context).apply { setTypeface(typeface, Typeface.BOLD) }
    private val bar = ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal).apply {
        max = 100
    }
    private val detail = TextView(context)
    private val hint = TextView(context).apply {
        text = "You can switch apps: the export keeps running (see the notification)."
        textSize = 12f
    }
    private var progress: ExportProgress? = null
    private var ticking = false
    // The loop ends because both ways of stopping the panel - stop() and
    // onDetachedFromWindow() - clear ticking and remove this callback, and
    // both run on the main thread, so a tick can never be in flight across a
    // stop. The "not ticking any more, give up" return that used to sit here
    // was therefore unreachable: no test could cause it, and the gate counted
    // it as an open arm for a state the screen cannot be in.
    private val tick = object : Runnable {
        override fun run() {
            render()
            postDelayed(this, TICK_MS)
        }
    }

    init {
        orientation = VERTICAL
        visibility = GONE
        addView(headline)
        val density = resources.displayMetrics.density
        addView(bar, LayoutParams(LayoutParams.MATCH_PARENT, (12 * density).toInt()).apply {
            topMargin = (4 * density).toInt()
            bottomMargin = (4 * density).toInt()
        })
        addView(detail)
        addView(hint)
    }

    fun start(p: ExportProgress) {
        progress = p
        visibility = View.VISIBLE
        // A minutes-long export must not be cut off by the screen sleeping.
        keepScreenOn = true
        ExportService.begin(context.applicationContext, p)
        render()
        if (!ticking) {
            ticking = true
            postDelayed(tick, TICK_MS)
        }
    }

    fun stop() {
        ticking = false
        removeCallbacks(tick)
        progress = null
        keepScreenOn = false
        ExportService.end(context.applicationContext)
        visibility = View.GONE
    }

    fun render() {
        val s = progress?.snapshot() ?: return
        headline.text = if (s.percent >= 0) "${s.title} ${s.percent}%" else s.title
        bar.isIndeterminate = s.percent < 0
        if (s.percent >= 0) bar.progress = s.percent
        detail.text = listOf(s.stage, s.frames, s.speed, s.eta, s.elapsed)
            .filter { it.isNotEmpty() }.joinToString("\n")
    }

    override fun onDetachedFromWindow() {
        ticking = false
        removeCallbacks(tick)
        super.onDetachedFromWindow()
    }

    private companion object {
        const val TICK_MS = 400L
    }
}
