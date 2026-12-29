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
 * SoundCleaner on a device: measuring a recording's sound, deciding whether it
 * can be cleaned, and writing a cleaned copy through rnnoise. The noise remover
 * is native code and the rest runs on the platform codecs, so this is the only
 * place it can be proved.
 */
@RunWith(AndroidJUnit4::class)
class SoundCleanerTest {

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    private fun dir(): File {
        val d = File(context.getExternalFilesDir("mp4-evidence"), "cleaner")
        d.mkdirs()
        return d
    }

    @Test
    fun theSoundOfARecordingIsMeasured() {
        val clip = File(dir(), "measured.mp4")
        TestClips.avClip(clip)

        val levels = SoundCleaner.measure(clip)

        assertTrue("the sound was not found", levels.hasAudio)
        assertTrue("a silent peak: ${levels.peakDb}", levels.peakDb > -60.0)
        assertTrue("the duration is wrong: ${levels.durationMs}", levels.durationMs in 1500..2500)
    }

    @Test
    fun aRecordingWithNoSoundIsNotOfferedForCleaning() {
        val clip = File(dir(), "silent.mp4")
        TestClips.videoOnly(clip)

        val plan = SoundCleaner.plan(clip)

        assertFalse("a silent clip was offered for cleaning", plan.usable)
        assertTrue("the reason does not say what is wrong: '${plan.reason}'", plan.reason.isNotBlank())
        assertFalse(plan.levels.hasAudio)
    }

    @Test
    fun aCleanedCopyIsWrittenBesideTheOriginal() {
        val source = File(dir(), "to-clean.mp4")
        val target = File(dir(), "cleaned.mp4")
        TestClips.avClip(source)

        val result = SoundCleaner.clean(source, target)

        assertTrue("no audio frames were processed", result.framesProcessed > 0)
        assertTrue("the cleaned file is empty", target.length() > 0)
        assertTrue("no sound in the cleaned copy", result.audioSamples > 0)
        assertTrue("the picture was lost", result.videoSamples > 0)
        assertTrue("the source was emptied", source.length() > 0)
        assertTrue("the before level is missing: ${result.beforeDb}", result.beforeDb > -60.0)
        assertTrue("the summary says nothing: '${result.summary()}'", result.summary().isNotBlank())
    }

    /**
     * A file that is not a clip at all: junk bytes with an mp4 name.
     *
     * The decoder's own failure path - setDataSource refusing the file - is the one way into the
     * catch that turns a broken file into an empty measurement instead of a crash, and the screen
     * can reach it with anything a user picks that turns out not to be a recording. Nothing may be
     * thrown and nothing may be offered for cleaning.
     */
    @Test
    fun aFileThatIsNotAClipIsAnEmptyMeasurementNotACrash() {
        val junk = File(dir(), "not-a-clip.mp4")
        junk.writeBytes(ByteArray(4_096) { (it % 251).toByte() })

        val levels = SoundCleaner.measure(junk)

        assertFalse("junk was measured as having sound", levels.hasAudio)
        assertFalse("junk was offered for cleaning", SoundCleaner.plan(junk).usable)
        assertTrue("a broken file wrote something", junk.length() > 0)
    }

    @Test(expected = IOException::class)
    fun cleaningASilentRecordingIsRefused() {
        val source = File(dir(), "silent-source.mp4")
        TestClips.videoOnly(source)

        SoundCleaner.clean(source, File(dir(), "never.mp4"))
    }
}
