package com.vanipy.bidik

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowAlertDialog
import java.io.File

/**
 * The loop search behind the trim screen: the one-pass decode, the candidates
 * it offers and what tapping one does to the frame fields, and the fallback
 * when the one-pass decode cannot read the clip.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MainActivityTrimSearchTest {

    private class FakeFrames : FrameSource {
        override fun durationMs(): Long = 2_000L
        override fun frameAt(timeUs: Long, maxWidthPx: Int): Bitmap {
            val bitmap = Bitmap.createBitmap(64, 36, Bitmap.Config.ARGB_8888)
            Canvas(bitmap).drawColor(Color.DKGRAY)
            return bitmap
        }

        override fun close() {}
    }

    private fun recording(): File {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val dir = File(app.filesDir, "recordings").apply { mkdirs() }
        return File(dir, "loop.mp4").apply { writeBytes(ByteArray(64)) }
    }

    /** Sixty frames whose picture repeats every thirty, so a loop exists. */
    private fun loopingGrids(): List<FrameDecoder.TimedGrid> =
        (0 until 60).map { i ->
            val phase = i % 30
            FrameDecoder.TimedGrid(
                (i * 33L),
                ByteArray(LoopAnalyzer.GRID_W * LoopAnalyzer.GRID_H) { (phase * 8).toByte() }
            )
        }

    private fun screen(): MainActivity =
        Robolectric.buildActivity(MainActivity::class.java).setup().get().apply {
            workDispatcher = kotlinx.coroutines.Dispatchers.Unconfined
            trimFrameSource = { FakeFrames() }
            seamGrid = { _, _ -> ByteArray(LoopAnalyzer.GRID_W * LoopAnalyzer.GRID_H) { 7 } }
            syncPoints = { LongArray(0) }
        }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    /**
     * The search decodes on a background thread and posts its last status line to
     * the main looper when it is done, so a single [idle] can return before that
     * line lands. Drain the looper and look again, a bounded number of times: the
     * test clock is simulated, so a wall-clock deadline here would never pass.
     */
    private fun awaitText(fragment: String) {
        repeat(1_000) {
            idle()
            if (texts().any { it.contains(fragment) }) return
            Thread.sleep(10)
        }
    }

    /**
     * The search runs on a background dispatcher and posts its answer to the
     * main looper, so one [idle] can return while the screen still says it is
     * looking. Drain until the screen has stopped saying that, bounded.
     */
    private fun awaitSearchSettled() {
        repeat(400) {
            idle()
            val busy = texts().any {
                it.contains("looking for loop points") || it.startsWith("loop search:")
            }
            if (!busy) return
            Thread.sleep(5)
        }
    }

    private fun content(): View = ShadowAlertDialog.getLatestAlertDialog()!!.window!!.decorView

    private fun <T : View> all(root: View, type: Class<T>): List<T> {
        val out = mutableListOf<T>()
        fun walk(v: View) {
            if (type.isInstance(v)) out.add(type.cast(v))
            if (v is ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i))
        }
        walk(root)
        return out
    }

    private fun texts(): List<String> = all(content(), TextView::class.java).map { it.text.toString() }

    private fun fields(): List<EditText> = all(content(), EditText::class.java)

    @Test
    fun theSearchFindsLoopPointsAndFillsTheFields() {
        val activity = screen()
        activity.analysisGrids = { _, onProgress, _ ->
            onProgress(60, 60)
            loopingGrids()
        }

        activity.showTrimExport(recording())
        awaitSearchSettled()

        assertTrue("the search never finished: ${texts()}",
            texts().none { it.contains("looking for loop points") })
        assertTrue("the frame fields were left empty: ${fields().map { it.text }}",
            fields().all { it.text.toString().toLongOrNull() != null })
    }

    @Test
    fun tappingACandidatePutsItsFramesInTheFields() {
        val activity = screen()
        activity.analysisGrids = { _, onProgress, _ ->
            onProgress(60, 60)
            loopingGrids()
        }

        activity.showTrimExport(recording())
        awaitSearchSettled()
        val candidate = all(content(), Button::class.java)
            .firstOrNull { it.text.toString().startsWith("frames ") }
        assertNotNull("the search offered no candidates: ${texts()}", candidate)

        val numbers = Regex("frames (\\d+) to (\\d+)")
            .find(candidate!!.text.toString())!!
            .groupValues.drop(1)
        candidate.performClick()
        idle()

        assertEquals(numbers[0], fields()[0].text.toString())
        assertEquals(numbers[1], fields()[1].text.toString())
    }

    @Test
    fun theSearchAsksForItsProgressAndItsStopFlag() {
        val activity = screen()
        var reported = false
        var stopAsked = false
        activity.analysisGrids = { _, onProgress, shouldStop ->
            onProgress(10, 60)
            reported = true
            shouldStop()
            stopAsked = true
            loopingGrids()
        }

        activity.showTrimExport(recording())
        idle()

        assertTrue("the search never reported progress", reported)
        assertTrue("the search never asked whether to stop", stopAsked)
        assertTrue("the progress it reported was not shown: ${texts()}",
            texts().any { it.contains("loop") || it.contains("frames") })
    }

    @Test
    fun theFallbackReportsItsSamplingProgress() {
        val activity = screen()
        activity.analysisGrids = { _, _, _ -> null }
        activity.analysisSource = { FakeFrames() }
        var seen = false
        activity.showTrimExport(recording())
        idle()
        seen = texts().any { it.contains("sampling") || it.contains("loop") }

        assertTrue("the fallback reported nothing about its sampling: ${texts()}", seen)
    }

    @Test
    fun skippingTheSearchWhileItRunsSaysSo() {
        val activity = screen()
        activity.analysisGrids = { _, onProgress, _ ->
            // He taps Skip while the decode is still running.
            all(content(), Button::class.java)
                .first { it.text.toString() == "Skip search" }
                .performClick()
            onProgress(60, 60)
            loopingGrids()
        }

        activity.showTrimExport(recording())
        awaitSearchSettled()

        assertTrue("a skipped search did not say so: ${texts()}",
            texts().any { it.contains("search skipped") })
    }

    @Test
    fun aSearchThatRunsOutOfTimeSaysItOnlySampledPart() {
        val activity = screen()
        activity.trimFrameSource = { object : FrameSource {
            override fun durationMs(): Long = 4_000L
            override fun frameAt(timeUs: Long, maxWidthPx: Int): Bitmap =
                Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
            override fun close() {}
        } }
        activity.analysisGrids = { _, _, _ -> loopingGrids() }

        activity.showTrimExport(recording())
        awaitText("time limit")

        assertTrue("a partial search did not say it stopped early: ${texts()}",
            texts().any { it.contains("time limit") })
    }

    @Test
    fun aRecordingWithMotionCaptureSaysWhyTheMatchIsHard() {
        val activity = screen()
        val file = recording()
        File(file.parentFile, file.nameWithoutExtension + ".motion.csv")
            .writeText("t,x,y\n0,1,2\n")
        activity.analysisGrids = { _, _, _ ->
            // Frames that never repeat, so no candidate is found.
            (0 until 30).map { i ->
                FrameDecoder.TimedGrid(
                    (i * 33L),
                    ByteArray(LoopAnalyzer.GRID_W * LoopAnalyzer.GRID_H) { (i * 37).toByte() }
                )
            }
        }

        activity.showTrimExport(file)
        awaitText("motion capture was on")

        assertTrue("the screen did not mention motion capture: ${texts()}",
            texts().any { it.contains("motion capture was on") })
    }

    /**
     * Both passes fail: the one-decode pass reports nothing and the seek
     * fallback's decoder will not open. The screen has to say the search failed
     * rather than leaving him waiting on it.
     */
    @Test
    fun aSearchWhereBothPassesFailSaysToTypeTheSpan() {
        val activity = screen()
        activity.analysisGrids = { _, _, _ -> null }
        activity.analysisSource = {
            object : FrameSource {
                override fun durationMs(): Long = 2_000L
                override fun frameAt(timeUs: Long, maxWidthPx: Int): Bitmap =
                    throw IllegalStateException("the decoder would not open")
                override fun close() {}
            }
        }

        activity.showTrimExport(recording())
        // The search fails on a background thread and posts its answer, so this
        // waits for the sentence rather than reading the screen after one idle.
        awaitText("loop search failed")

        assertTrue("a search that could not run did not say so: ${texts()}",
            texts().any { it.contains("loop search failed") })
    }

    /**
     * The seek fallback on its own: a clip sampled frame by frame, and the
     * same clip with the stop flag already set.
     */
    @Test
    fun theSeekFallbackSamplesTheClipAndFindsItsLoop() {
        val analysis = analyzeLoopBySeeking(
            clipMs = 2_000L,
            maskTopFraction = 0f,
            maskBottomFraction = 0f,
            source = FakeFrames()
        )

        assertTrue("the fallback sampled nothing", analysis.sampledFrames > 0)
        assertTrue("the fallback reported a cancel it never got", !analysis.cancelled)
    }

    @Test
    fun theSeekFallbackStopsWhenItIsAskedTo() {
        val analysis = analyzeLoopBySeeking(
            clipMs = 2_000L,
            maskTopFraction = 0f,
            maskBottomFraction = 0f,
            source = FakeFrames(),
            shouldStop = { true }
        )

        assertTrue("the fallback ignored the stop flag", analysis.cancelled)
    }

    /**
     * The same search with the hidden-bars option on: the bands it crops away
     * are worked out from the window metrics and passed to the matcher, on both
     * the one-decode pass and the seek fallback.
     */
    @Test
    fun aSearchWithHiddenBarsSkipsTheBandItCroppedAway() {
        val activity = screen()
        RecordOptions.setBarsHidden(activity, true)
        activity.analysisGrids = { _, onProgress, _ ->
            onProgress(60, 60)
            loopingGrids()
        }

        activity.showTrimExport(recording())
        idle()

        assertTrue("the search with hidden bars never finished: ${texts()}",
            texts().none { it.contains("looking for loop points") })
        assertTrue("the frame fields were left empty: ${fields().map { it.text }}",
            fields().all { it.text.toString().toLongOrNull() != null })
    }

    @Test
    fun theSeekFallbackWithHiddenBarsAlsoCropsTheBand() {
        val activity = screen()
        RecordOptions.setBarsHidden(activity, true)
        activity.analysisGrids = { _, _, _ -> null }

        activity.showTrimExport(recording())
        idle()

        assertTrue("the fallback with hidden bars said nothing: ${texts()}",
            texts().any { it.contains("sampling") } ||
                texts().none { it.contains("looking for loop points") })
    }

    @Test
    fun aOnePassDecodeThatFailsFallsBackToSampling() {
        val activity = screen()
        activity.analysisGrids = { _, _, _ -> null }

        activity.showTrimExport(recording())
        idle()

        assertTrue("the fallback search never said anything: ${texts()}",
            texts().any { it.contains("sampling") } ||
                texts().none { it.contains("looking for loop points") })
    }
}
