package com.vanipy.bidik

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.FileOutputStream

/**
 * The level meter at his phone's size, drawn in each state it can be in.
 *
 * He reads the screen at arm's length while holding the phone up to record,
 * so the question this render answers is whether one glance says "nothing",
 * "too quiet", "good" or "too loud" without reading a number. The five
 * states are drawn stacked at 411 dp wide, the width of his A24.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-420dpi")
class LevelMeterRenderTest {

    @Test
    fun theMeterInEveryState() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val column = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFF101010.toInt())
            setPadding(24, 24, 24, 24)
        }
        // Digital silence, room tone, a quiet voice, a good take, and a shout.
        val peaks = listOf(0, 53, 900, 8_000, 30_000)
        for (peak in peaks) {
            val label = TextView(context).apply {
                text = "peak $peak (${"%.0f".format(LevelMeter.db(peak))} dBFS)"
                setTextColor(0x88FFFFFF.toInt())
                textSize = 11f
            }
            val meter = LevelMeterView(context)
            meter.show(LevelMeter.state(peak, peak, 0))
            column.addView(label, LinearLayout.LayoutParams(-1, -2))
            column.addView(meter, LinearLayout.LayoutParams(-1, -2))
            println("peak=$peak label='${meter.labelText()}' level=${meter.levelPercent()} " +
                "peakMarker=${meter.peakPercent()} reading=${meter.reading()}")
        }

        val dm = context.resources.displayMetrics
        val w = dm.widthPixels
        column.measure(
            View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        )
        column.layout(0, 0, w, column.measuredHeight)
        val bmp = Bitmap.createBitmap(w, column.measuredHeight, Bitmap.Config.ARGB_8888)
        column.draw(Canvas(bmp))
        val out = File("build/reports/bidik-level-meter.png").apply { parentFile?.mkdirs() }
        FileOutputStream(out).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        assertTrue("render missing: $out", out.exists() && out.length() > 3_000)

        // One state's worth of the arithmetic, so the render is not the only check.
        assertEquals(LevelMeter.Reading.SILENT, LevelMeter.readingFor(0))
        assertEquals(LevelMeter.Reading.TOO_QUIET, LevelMeter.readingFor(53))
        assertEquals(LevelMeter.Reading.GOOD, LevelMeter.readingFor(8_000))
        assertEquals(LevelMeter.Reading.TOO_LOUD, LevelMeter.readingFor(30_000))
        assertEquals("the microphone is delivering nothing", LevelMeter.summary(40, 0))
        assertEquals("the microphone hears the room but not a voice", LevelMeter.summary(40, 41))
        assertEquals("the microphone hears you", LevelMeter.summary(40, 8_000))
    }

    @Test
    fun thereIsNoVerdictBeforeThereIsAReading() {
        // He saw "no signal" printed beside "checking the microphone...",
        // which is the meter answering before it has measured anything.
        val checking = LevelMeter.checking()
        assertEquals(LevelMeter.Reading.CHECKING, checking.reading)
        assertEquals("the meter must say nothing before a reading", "", checking.label)
        assertEquals(0, checking.levelPercent)
        assertEquals(0, checking.peakPercent)
        // A real zero still says what it is: that is a reading.
        assertEquals("no signal", LevelMeter.state(0, 0, Long.MAX_VALUE).label)
    }

    @Test
    fun thePeakMarkerFallsBackAfterTheHold() {
        val held = LevelMeter.state(8_000, 30_000, 100)
        assertTrue("the marker holds the loud moment", held.peakPercent > held.levelPercent)
        val later = LevelMeter.state(8_000, 30_000, LevelMeter.PEAK_HOLD_MS + 1)
        assertEquals("and drops back after the hold", later.levelPercent, later.peakPercent)
    }
}
