package com.vanipy.bidik

import android.app.Application
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import java.io.File
import kotlin.math.abs

/**
 * Noise removal: the button, the honest answer when the native remover is
 * not there, and the resampler that feeds it.
 *
 * The host has no arm64 library and no audio hardware, so what is checked
 * here is everything except rnnoise itself: that the feature appears where
 * it should, that a missing library is reported instead of crashing, and
 * that the streaming resampler produces the right number of samples at the
 * right level.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SoundCleanTest {

    private fun app(): Application = ApplicationProvider.getApplicationContext()

    private fun aRecording(name: String): File {
        val dir = RecordingStore.dir(app())
        dir.mkdirs()
        return File(dir, name).apply { writeBytes(ByteArray(2_048) { it.toByte() }) }
    }

    @Test
    fun aSavedVideoOffersCleanUpAndAGifDoesNot() {
        val mp4 = aRecording("bidik-20261215-160000.mp4")
        val gif = File(RecordingStore.dir(app()), "bidik-20261215-160001.gif").apply {
            writeBytes(ByteArray(1_024) { it.toByte() })
        }
        val activity = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        Thread.sleep(1_500)
        assertTrue(
            "a saved MP4 must offer background-noise removal",
            findButton(activity.window.decorView, "Clean up")
        )
        mp4.delete()
        activity.renderRecordSection()
        assertFalse(
            "a GIF has no sound track to clean",
            findButton(activity.window.decorView, "Clean up")
        )
        gif.delete()
    }

    @Test
    fun aMissingNativeLibraryIsReportedInsteadOfCrashing() {
        // The host has no libbidikrnnoise.so, which is the case the phone
        // must survive if an ABI is ever missing.
        assertFalse("the native remover cannot load on the build host", Rnnoise.available)
        val mp4 = aRecording("bidik-20261215-160100.mp4")
        val plan = SoundCleaner.plan(mp4)
        assertFalse("nothing can be cleaned without the remover", plan.usable)
        assertTrue(
            "the reason must name the remover: ${plan.reason}",
            plan.reason.contains("noise remover")
        )
        var threw = false
        try {
            SoundCleaner.clean(mp4, File(RecordingStore.dir(app()), "out.mp4"))
        } catch (e: Exception) {
            threw = true
        }
        assertTrue("cleaning must fail cleanly, not crash", threw)
        mp4.delete()
    }

    @Test
    fun theResamplerPassesTheSameRateThrough() {
        val resampler = LinearResampler(48_000)
        resampler.setInputRate(48_000)
        val pcm = ShortArray(960) { (it % 100).toShort() }
        val out = ArrayList<Float>()
        resampler.feed(pcm, 960, 1, out)
        assertEquals("same rate, same count", 960, out.size)
        assertEquals(
            pcm[7].toFloat() / Short.MAX_VALUE,
            out[7],
            0.0001f
        )
    }

    @Test
    fun theResamplerTurnsFortyFourOneIntoFortyEight() {
        val resampler = LinearResampler(48_000)
        resampler.setInputRate(44_100)
        // 0.1 s of a constant level, in two chunks so the carry matters.
        val pcm = ShortArray(4_410) { 16_000 }
        val out = ArrayList<Float>()
        resampler.feed(pcm, 2_205, 1, out)
        resampler.feed(pcm, 2_205, 1, out)
        // 4,410 samples at 44.1 kHz is 4,800 at 48 kHz, less the one
        // sample the interpolator needs to look ahead.
        assertTrue("expected about 4,800 samples, got ${out.size}", out.size in 4_795..4_800)
        for (value in out) {
            assertEquals("a constant level must stay constant", 16_000f / Short.MAX_VALUE, value, 0.001f)
        }
    }

    @Test
    fun theResamplerMixesStereoDownToMono() {
        val resampler = LinearResampler(48_000)
        resampler.setInputRate(48_000)
        // Left at +half scale, right silent: mono is half of that.
        val pcm = ShortArray(8) { if (it % 2 == 0) 16_000 else 0 }
        val out = ArrayList<Float>()
        resampler.feed(pcm, 4, 2, out)
        assertEquals(4, out.size)
        for (value in out) {
            assertTrue(
                "the two channels must be averaged: $value",
                abs(value - 8_000f / Short.MAX_VALUE) < 0.001f
            )
        }
    }

    companion object {
        fun findButton(v: View, label: String): Boolean {
            if (v is Button && v.text.toString() == label) return true
            if (v is ViewGroup) {
                for (i in 0 until v.childCount) {
                    if (findButton(v.getChildAt(i), label)) return true
                }
            }
            return false
        }
    }
}
