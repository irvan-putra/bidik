package com.vanipy.bidik

import android.content.Intent
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * The two dub-screen seams that only a device can run: the muxer a save goes
 * through, and the microphone list the screen shows.
 *
 * `dubMuxer` defaults to DubMuxer.dub, which encodes AAC and copies a real
 * container, and `deviceDetails` defaults to the phone's own audio devices.
 * A JVM has neither, so both defaults sit unrun in every unit test and are the
 * only thing left uncovered in DubActivity besides each other. Nothing here
 * overrides a seam: the point is to run what the phone runs.
 *
 * Written but not yet run - there is no emulator on the machine that wrote it,
 * so the CI emulator job is what proves it. If a device refuses a codec, the
 * failure names it.
 */
@RunWith(AndroidJUnit4::class)
class DubActivityRealSeamsDeviceTest {

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    private fun dir(): File {
        val d = File(context.getExternalFilesDir("mp4-evidence"), "dub-seams")
        d.mkdirs()
        return d
    }

    /**
     * A dub screen on the main thread, handed to [block] while it is up.
     *
     * `DubActivity()` on the instrumentation thread throws before any seam runs:
     * an Activity builds a Handler in its constructor, and that thread has no
     * Looper. So the screen is launched the way the app launches it, with a real
     * clip as its source, and the seams are called on the test thread while it
     * is alive.
     */
    private fun <T> onTheDubScreen(block: (DubActivity) -> T): T {
        val recordings = RecordingStore.dir(context).apply { mkdirs() }
        val open = File(recordings, "dub-screen-open.mp4")
        TestClips.avClip(open)
        val intent = Intent(context, DubActivity::class.java)
            .putExtra(DubActivity.EXTRA_SOURCE, open.name)
        var out: T? = null
        ActivityScenario.launch<DubActivity>(intent).use { scenario ->
            lateinit var activity: DubActivity
            scenario.onActivity { activity = it }
            out = block(activity)
        }
        @Suppress("UNCHECKED_CAST")
        return out as T
    }

    /** A spool holding one second of a loud alternating take. */
    private fun take(name: String): DubSpool {
        val spool = DubSpool(File(dir(), name))
        val frames = DubTimeline.SAMPLE_RATE
        val pcm = ShortArray(frames * spool.channels) { i ->
            if (i % 2 == 0) 8_000.toShort() else (-8_000).toShort()
        }
        spool.writeAtBytes(0, pcm, frames)
        return spool
    }

    /**
     * The save's real muxer, reached through the screen's own default. This is
     * the arm the save's success side runs on a phone: a real clip in, a real
     * dubbed file out, with the take as the only audio track.
     */
    @Test
    fun theSaveSeamDubsAClipWithTheTakeAsItsAudio() {
        val source = File(dir(), "seam-source.mp4")
        TestClips.avClip(source)
        val spool = take("seam-take.pcm")
        val target = File(dir(), "seam-dubbed.mp4").apply { delete() }
        val progress = mutableListOf<Pair<Long, Long>>()

        val result = onTheDubScreen { activity ->
            activity.dubMuxer(source, spool, target, false) { done, total ->
                progress.add(done to total)
            }
        }

        assertTrue("the seam copied no video: ${result.videoSamples}", result.videoSamples > 0)
        assertTrue("the take did not become the audio track: ${result.audioSamples}", result.audioSamples > 0)
        assertTrue("the dubbed file is empty", target.length() > 0)
        assertTrue("the seam reported no progress", progress.isNotEmpty())
        assertTrue("the level line says nothing: '${result.levelLine()}'", result.levelLine().isNotBlank())
        spool.close()
    }

    /** The same seam with the boost on, so the gain arm runs on a device too. */
    @Test
    fun theSaveSeamReportsTheGainWhenTheTakeIsBoosted() {
        val source = File(dir(), "seam-quiet-source.mp4")
        TestClips.avClip(source)
        val spool = take("seam-quiet-take.pcm")
        val target = File(dir(), "seam-boosted.mp4").apply { delete() }

        val result = onTheDubScreen { activity ->
            activity.dubMuxer(source, spool, target, true, null)
        }

        assertTrue("a quiet take was not made louder: ${result.gainDb} dB", result.gainDb > 0.0)
        assertTrue("the boosted dub is empty", target.length() > 0)
        spool.close()
    }

    /**
     * The microphone list the screen shows, through its default. A device
     * reports its own inputs; the emulator's list is what this reads, and an
     * empty one is a failure rather than a pass, because an empty list would
     * leave the per-device line unrun and read as a gap that is not one.
     */
    @Test
    fun theDeviceListSeamNamesThisDevicesMicrophones() {
        val details = onTheDubScreen { activity -> activity.deviceDetails(context) }

        assertNotNull("the seam returned no list", details)
        assertTrue(
            "this device reported no audio inputs at all, so the per-device line cannot run here",
            details.isNotEmpty()
        )
        for (detail in details) {
            assertTrue("an empty device line: '$detail'", detail.isNotBlank())
        }
    }
}
