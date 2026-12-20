package com.vanipy.bidik

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.IOException

/**
 * AudioLoudness on a device: measuring a recording's real peak, working out the
 * one gain that lifts it, and writing the louder copy through the codecs. The
 * picture is copied, the sound is re-encoded, so this needs the platform codecs
 * and a real clip.
 */
@RunWith(AndroidJUnit4::class)
class AudioLoudnessTest {

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    private fun dir(): File {
        val d = File(context.getExternalFilesDir("mp4-evidence"), "loudness")
        d.mkdirs()
        return d
    }

    @Test
    fun thePeakOfARecordingIsMeasured() {
        val clip = File(dir(), "measured.mp4")
        TestClips.avClip(clip)

        val levels = AudioLoudness.measure(clip)

        assertTrue("the sound was not found", levels.hasAudio)
        assertTrue("a silent peak: ${levels.peakDb}", levels.peakDb > -60.0)
        assertTrue(
            "the mean is above the peak: ${levels.meanDb} vs ${levels.peakDb}",
            levels.meanDb <= levels.peakDb
        )
        assertTrue("the duration is wrong: ${levels.durationMs}", levels.durationMs in 1500..2500)
    }

    @Test
    fun thePlanLiftsThePeakWithoutClippingIt() {
        val clip = File(dir(), "planned.mp4")
        TestClips.avClip(clip)

        val plan = AudioLoudness.plan(clip)

        assertTrue("a plan with no sound in it", plan.levels.hasAudio)
        assertTrue("the gain would clip: ${plan.afterPeakDb} dB", plan.afterPeakDb <= 0.5)
        assertTrue("the gain is nonsense: ${plan.gain}", plan.gain > 0.0)
    }

    @Test
    fun aLouderCopyIsWrittenBesideTheOriginal() {
        val source = File(dir(), "to-boost.mp4")
        val target = File(dir(), "louder.mp4")
        TestClips.avClip(source)
        val plan = AudioLoudness.plan(source)

        val result = AudioLoudness.boost(source, target, plan.gain)

        assertTrue("the louder file is empty", target.length() > 0)
        assertTrue("no sound in the louder copy", result.audioSamples > 0)
        assertTrue("the picture was lost", result.videoSamples > 0)
        assertTrue("the source was emptied", source.length() > 0)
        assertTrue(
            "the after level is missing: ${result.afterDb} vs ${result.beforeDb}",
            result.afterDb > result.beforeDb - 0.01
        )
    }

    @Test
    fun aRecordingWithNoSoundCannotBeMadeLouder() {
        val source = File(dir(), "silent.mp4")
        TestClips.videoOnly(source)

        val levels = AudioLoudness.measure(source)
        assertFalse("a silent clip measured as having sound", levels.hasAudio)

        var refused = false
        try {
            AudioLoudness.boost(source, File(dir(), "never.mp4"), 2.0)
        } catch (_: IOException) {
            refused = true
        }
        assertTrue("boosting a silent clip was allowed", refused)
    }
}
