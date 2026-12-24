package com.vanipy.bidik

import android.media.MediaRecorder
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The two entry points the live meter and the diagnosis use. Both hand the
 * work to MicCapture; what is pinned here is that they exist, that their
 * default arguments are the ones the callers rely on, and that a source that
 * cannot be opened comes back as -1 instead of an exception.
 */
@RunWith(RobolectricTestRunner::class)
class MicProbeStreamTest {

    @Test
    fun measureWithItsDefaultsReportsAPeakOrMinusOne() {
        val peak = MicProbe.measure(MediaRecorder.AudioSource.MIC)
        assertTrue("peak $peak", peak == -1 || peak in 0..100)
    }

    @Test
    fun streamWithItsDefaultsReportsAPeakOrMinusOne() {
        val levels = mutableListOf<Int>()
        val peak = MicProbe.stream(MediaRecorder.AudioSource.CAMCORDER, 40) { levels.add(it) }
        assertTrue("peak $peak", peak == -1 || peak in 0..100)
        assertTrue("every reported level is a percentage", levels.all { it in 0..100 })
    }
}
