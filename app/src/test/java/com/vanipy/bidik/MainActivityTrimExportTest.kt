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
import java.io.IOException
import java.util.concurrent.CancellationException

/**
 * The two exports on the trim screen: the frame fields that must make sense
 * before anything runs, the wraparound warning before a GIF, and what the
 * screen says when an export is saved, cancelled, runs out of memory or fails.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MainActivityTrimExportTest {

    private class FakeFrames : FrameSource {
        override fun durationMs(): Long = 20_000L
        override fun frameAt(timeUs: Long, maxWidthPx: Int): Bitmap {
            val bitmap = Bitmap.createBitmap(64, 36, Bitmap.Config.ARGB_8888)
            Canvas(bitmap).drawColor(Color.DKGRAY)
            return bitmap
        }

        override fun close() {}
    }

    private fun recording(name: String = "take.mp4"): File {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val dir = File(app.filesDir, "recordings").apply { mkdirs() }
        return File(dir, name).apply { writeBytes(ByteArray(64)) }
    }

    private fun screen(): MainActivity =
        Robolectric.buildActivity(MainActivity::class.java).setup().get().apply {
            workDispatcher = kotlinx.coroutines.Dispatchers.Unconfined
            trimFrameSource = { FakeFrames() }
            seamGrid = { _, _ -> ByteArray(LoopAnalyzer.GRID_W * LoopAnalyzer.GRID_H) { 7 } }
        }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    /**
     * Waits for the screen to reach a state, instead of counting idles.
     *
     * The export runs on a dispatcher and comes back to the main looper, so how
     * many hops it takes is not something a test should know: it waits for what
     * the person would see, and fails with the message if it never appears.
     */
    private fun awaitUntil(message: String, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 5_000
        while (System.currentTimeMillis() < deadline) {
            idle()
            if (condition()) return
            Thread.sleep(5)
        }
        assertTrue(message, condition())
    }

    /**
     * The trim screen's own dialog. Reading "the latest dialog" is a trap here:
     * the export path can put a second dialog on screen (the wraparound
     * warning), and the trim screen keeps running behind it. This finds the
     * trim dialog by its title so the assertions always read the screen the
     * user is looking at.
     */
    private fun content(): View {
        val dialogs = ShadowAlertDialog.getShownDialogs()
            .filter { it.isShowing }
        val trim = dialogs.lastOrNull {
            shadowOf(it).title?.toString()?.startsWith("trim ") == true
        } ?: dialogs.last()
        return trim.window!!.decorView
    }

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

    private fun button(label: String): Button =
        all(content(), Button::class.java).first { it.text.toString() == label }

    private fun setSpan(start: String, end: String) {
        val fields = all(content(), EditText::class.java)
        fields[0].setText(start)
        fields[1].setText(end)
    }

    /**
     * Opens the trim screen and waits for the loop search to stop writing to
     * the status line, so an export's own message is the last one written. The
     * search and an export share that line, and a test that exports while the
     * search is still talking is testing the race, not the export.
     */
    private fun openTrim(activity: MainActivity, file: File = recording()) {
        activity.showTrimExport(file)
        idle()
        repeat(40) {
            val busy = texts().any {
                it.contains("looking for loop points") || it.startsWith("loop search:")
            }
            if (!busy) return@repeat
            Thread.sleep(50)
            idle()
        }
    }

    @Test
    fun aGifExportWithNoFrameNumbersSaysWhatIsMissing() {
        val activity = screen()
        openTrim(activity)
        setSpan("", "")

        button("Export GIF").performClick()

        awaitUntil("the screen did not ask for frame numbers: ${texts()}") {
            texts().any { it.contains("start/end need frame numbers") }
        }
    }

    @Test
    fun anMp4ExportWithNoFrameNumbersSaysWhatIsMissing() {
        val activity = screen()
        openTrim(activity)
        setSpan("", "")

        button("Export MP4").performClick()

        awaitUntil("the screen did not ask for frame numbers: ${texts()}") {
            texts().any { it.contains("start/end need frame numbers") }
        }
    }

    @Test
    fun aSpanThatDoesNotLoopWarnsBeforeExporting() {
        val activity = screen()
        var exported = false
        activity.gifExport = { _, _, _, partial, _, _ ->
            exported = true
            partial.writeBytes(ByteArray(8))
            GifExporter.Outcome(frames = 10, width = 64, height = 36, bytes = 8, durationMs = 300L)
        }
        activity.seamGrid = { _, timeMs ->
            val value = if (timeMs > 5_000L) 0 else 255
            ByteArray(LoopAnalyzer.GRID_W * LoopAnalyzer.GRID_H) { value.toByte() }
        }
        openTrim(activity)
        setSpan("0", "300")

        button("Export GIF").performClick()

        awaitUntil("the screen did not warn about the wraparound: ${texts()}") {
            texts().any { it.contains("does not loop") }
        }
        assertTrue("the export ran before he answered the warning", !exported)

        ShadowAlertDialog.getLatestAlertDialog()!!
            .getButton(android.app.AlertDialog.BUTTON_POSITIVE).performClick()
        idle()

        assertTrue("exporting anyway did not export", exported)
        val gifs = File(
            ApplicationProvider.getApplicationContext<Application>().filesDir, "recordings"
        ).listFiles()?.filter { it.name.endsWith(".gif") } ?: emptyList()
        assertTrue("the GIF he chose to export anyway is not on the phone", gifs.isNotEmpty())
    }

    @Test
    fun aGifExportThatIsSavedIsNamedOnScreen() {
        val activity = screen()
        var stopAsked = false
        activity.gifExport = { _, _, _, partial, _, shouldStop ->
            shouldStop()
            stopAsked = true
            partial.writeBytes(ByteArray(8))
            GifExporter.Outcome(frames = 10, width = 64, height = 36, bytes = 8, durationMs = 300L)
        }
        openTrim(activity)
        setSpan("0", "300")

        button("Export GIF").performClick()

        awaitUntil("the saved GIF was not named: ${texts()}") {
            texts().any { it.startsWith("saved ") && it.contains("64x36") }
        }
        assertTrue("the export never asked whether it should stop", stopAsked)
    }

    /**
     * The order that used to lose: the loop search finishes after the export
     * has already said the GIF was saved. What he is reading must stay the
     * export's message - the file is on the phone, and "loop search failed"
     * written over it tells him the wrong thing about it.
     */
    @Test
    fun aSearchThatFinishesAfterAnExportDoesNotOverwriteIt() {
        val activity = screen()
        val gate = java.util.concurrent.CountDownLatch(1)
        activity.workDispatcher = kotlinx.coroutines.Dispatchers.Default
        activity.analysisGrids = { _, _, _ ->
            gate.await(5, java.util.concurrent.TimeUnit.SECONDS)
            (0 until 60).map { i ->
                FrameDecoder.TimedGrid(
                    (i * 33L),
                    ByteArray(LoopAnalyzer.GRID_W * LoopAnalyzer.GRID_H) { ((i % 30) * 8).toByte() }
                )
            }
        }
        activity.gifExport = { _, _, _, partial, _, _ ->
            partial.writeBytes(ByteArray(8))
            GifExporter.Outcome(frames = 10, width = 64, height = 36, bytes = 8, durationMs = 300L)
        }

        activity.showTrimExport(recording())
        idle()
        setSpan("0", "300")
        button("Export GIF").performClick()

        // Waits for the saved line rather than polling a fixed number of times
        // with a flag that could only ever stay false.
        awaitUntil("the export never reported a saved GIF: ${texts()}") {
            texts().any { it.startsWith("saved ") }
        }

        gate.countDown()
        repeat(40) {
            idle()
            Thread.sleep(50)
        }
        idle()

        assertTrue("the loop search wrote over the export's message: ${texts()}",
            texts().any { it.startsWith("saved ") })
        assertTrue("the search's own message replaced the export's: ${texts()}",
            texts().none { it.contains("loop points found") || it.contains("loop search failed") })
    }

    @Test
    fun aCancelledGifExportSaysNothingWasSaved() {
        val activity = screen()
        activity.gifExport = { _, _, _, _, _, _ -> throw CancellationException("stopped") }
        openTrim(activity)
        setSpan("0", "300")

        button("Export GIF").performClick()

        awaitUntil("a cancelled export did not say so: ${texts()}") {
            texts().any { it == "export cancelled; nothing saved" }
        }
    }

    @Test
    fun aGifExportThatRunsOutOfMemorySaysToPickAShorterSpan() {
        val activity = screen()
        activity.gifExport = { _, _, _, _, _, _ -> throw OutOfMemoryError("heap") }
        openTrim(activity)
        setSpan("0", "300")

        button("Export GIF").performClick()

        awaitUntil("an out-of-memory export did not say so: ${texts()}") {
            texts().any { it.contains("GIF export ran out of memory") }
        }
    }

    @Test
    fun aGifThatIsBuiltButNotWrittenSaysSo() {
        val activity = screen()
        // The encoder reports success but leaves nothing on disk: the screen
        // must say the file could not be put in place, not that it saved.
        activity.gifExport = { _, _, _, _, _, _ ->
            GifExporter.Outcome(frames = 10, width = 64, height = 36, bytes = 0, durationMs = 300L)
        }
        openTrim(activity)
        setSpan("0", "300")

        button("Export GIF").performClick()

        awaitUntil("an empty GIF was reported as saved: ${texts()}") {
            texts().any { it.contains("could not move the GIF into place") }
        }
    }

    /**
     * The other half of that check. The three tests beside this one hand back a
     * result without writing the partial file at all, so the rename fails and
     * the second half of the condition is never asked. Here the file exists and
     * is empty - the encoder ran, wrote nothing, and the move succeeds - which
     * is the state that leaves him holding a GIF that will not open.
     */
    @Test
    fun aGifThatMovedButIsEmptySaysSo() {
        val activity = screen()
        activity.gifExport = { _, _, _, partial, _, _ ->
            partial.writeBytes(ByteArray(0))
            GifExporter.Outcome(frames = 10, width = 64, height = 36, bytes = 0, durationMs = 300L)
        }
        openTrim(activity)
        setSpan("0", "300")

        button("Export GIF").performClick()

        awaitUntil("an empty GIF was reported as saved: ${texts()}") {
            texts().any { it.contains("could not move the GIF into place") }
        }
    }

    @Test
    fun anMp4ThatIsCutButNotWrittenSaysSo() {
        val activity = screen()
        activity.trimMp4 = { _, _, _, _, _, _ ->
            Mp4Trimmer.Result(actualStartMs = 0L, durationMs = 10_000L,
                videoSamples = 300, audioSamples = 0)
        }
        openTrim(activity)
        setSpan("0", "300")

        button("Export MP4").performClick()

        awaitUntil("an empty MP4 was reported as saved: ${texts()}") {
            texts().any { it.contains("could not move the video into place") }
        }
    }

    @Test
    fun anExactMp4ThatIsCutButNotWrittenSaysSo() {
        val activity = screen()
        activity.trimMp4Exact = { _, _, _, _, _, _, _ ->
            Mp4ExactTrimmer.Result(durationMs = 10_000L, videoSamples = 300, audioSamples = 0)
        }
        openTrim(activity)
        setSpan("0", "300")
        all(content(), android.widget.CheckBox::class.java).first().isChecked = true

        button("Export MP4").performClick()

        awaitUntil("an empty exact MP4 was reported as saved: ${texts()}") {
            texts().any { it.contains("could not move the video into place") }
        }
    }

    @Test
    fun anMp4CutThatIsSavedIsNamedOnScreen() {
        val activity = screen()
        activity.trimMp4 = { _, _, _, partial, _, _ ->
            partial.writeBytes(ByteArray(8))
            Mp4Trimmer.Result(actualStartMs = 0L, durationMs = 10_000L,
                videoSamples = 300, audioSamples = 0)
        }
        openTrim(activity)
        setSpan("0", "300")

        button("Export MP4").performClick()

        awaitUntil("the saved MP4 was not named: ${texts()}") {
            texts().any { it.startsWith("saved ") && it.contains("300 frames") }
        }
    }

    @Test
    fun anExactMp4ExportSaysItStartsOnTheFrameHePicked() {
        val activity = screen()
        activity.trimMp4Exact = { _, _, _, partial, _, _, onFrame ->
            // The export reports frames as it goes; the checkpoint every
            // twentieth frame is what the log keeps if the process dies.
            onFrame(5, 300)
            onFrame(20, 300)
            partial.writeBytes(ByteArray(8))
            Mp4ExactTrimmer.Result(durationMs = 10_000L, videoSamples = 300, audioSamples = 48_000)
        }
        openTrim(activity)
        setSpan("0", "300")
        all(content(), android.widget.CheckBox::class.java).first().isChecked = true

        button("Export MP4").performClick()

        awaitUntil("the exact export did not report its frame: ${texts()}") {
            texts().any { it.contains("starts exactly at frame 0") && it.contains("with sound") }
        }
    }

    @Test
    fun anMp4ExportThatRunsOutOfMemorySaysToPickAShorterSpan() {
        val activity = screen()
        activity.trimMp4 = { _, _, _, _, _, _ -> throw OutOfMemoryError("heap") }
        openTrim(activity)
        setSpan("0", "300")

        button("Export MP4").performClick()

        awaitUntil("an out-of-memory MP4 export did not say so: ${texts()}") {
            texts().any { it.contains("MP4 export ran out of memory") }
        }
    }

    @Test
    fun anMp4ExportThatFailsSaysWhy() {
        val activity = screen()
        activity.trimMp4 = { _, _, _, _, _, _ -> throw IOException("the container refused") }
        openTrim(activity)
        setSpan("0", "300")

        button("Export MP4").performClick()

        awaitUntil("a failed export did not say why: ${texts()}") {
            texts().any { it.contains("MP4 export failed") }
        }
    }

    @Test
    fun anMp4ExportHeCancelsSaysNothingWasSaved() {
        val activity = screen()
        var cancelOffered = false
        activity.trimMp4 = { _, _, _, _, _, _ ->
            cancelOffered = all(content(), Button::class.java)
                .any { it.text.toString() == "Cancel export" && it.visibility == View.VISIBLE }
            throw CancellationException("stopped")
        }
        openTrim(activity)
        setSpan("0", "300")

        button("Export MP4").performClick()
        idle()
        button("Cancel export").performClick()

        awaitUntil("a cancelled export did not say so: ${texts()}") {
            texts().any { it == "export cancelled; nothing saved" }
        }
        assertTrue("the cancel control was not offered while the export ran", cancelOffered)
    }

    @Test
    fun anExportWhoseEndIsBeforeItsStartAsksForFrameNumbers() {
        val activity = screen()
        openTrim(activity)
        setSpan("40", "10")

        button("Export MP4").performClick()
        awaitUntil("an MP4 export with the end before the start did not say so: ${texts()}") {
            texts().any { it.contains("end after start") }
        }

        setSpan("40", "10")
        button("Export GIF").performClick()
        awaitUntil("a GIF export with the end before the start did not say so: ${texts()}") {
            texts().any { it.contains("end after start") }
        }
    }

    @Test
    fun aCutThatSnappedBackToAKeyframeSaysHowMuchEarlierItStarts() {
        val activity = screen()
        activity.trimMp4 = { _, startMs, _, partial, _, _ ->
            partial.writeBytes(ByteArray(8))
            Mp4Trimmer.Result(
                actualStartMs = startMs - 250L,
                durationMs = 9_000L,
                videoSamples = 300,
                audioSamples = 0
            )
        }
        openTrim(activity)
        setSpan("15", "300")

        button("Export MP4").performClick()

        awaitUntil("a cut that snapped to a keyframe did not say so: ${texts()}") {
            texts().any { it.contains("video starts 250ms earlier") }
        }
    }


    @Test
    fun aCutThatKeptTheSoundSaysSo() {
        val activity = screen()
        activity.trimMp4 = { _, _, _, partial, _, _ ->
            partial.writeBytes(ByteArray(8))
            Mp4Trimmer.Result(actualStartMs = 0L, durationMs = 10_000L,
                videoSamples = 300, audioSamples = 48_000)
        }
        openTrim(activity)
        setSpan("0", "300")

        button("Export MP4").performClick()

        awaitUntil("a cut that kept the sound did not say so: ${texts()}") {
            texts().any { it.startsWith("saved ") && it.contains("with sound") }
        }
    }

    @Test
    fun aCutThatKeptNoSoundDoesNotClaimAny() {
        val activity = screen()
        activity.trimMp4 = { _, _, _, partial, _, _ ->
            partial.writeBytes(ByteArray(8))
            Mp4Trimmer.Result(actualStartMs = 0L, durationMs = 10_000L,
                videoSamples = 300, audioSamples = 0)
        }
        openTrim(activity)
        setSpan("0", "300")

        button("Export MP4").performClick()

        awaitUntil("the saved cut was not named: ${texts()}") {
            texts().any { it.startsWith("saved ") && it.contains("300 frames") }
        }
        assertTrue(
            "a silent cut must not claim to have sound: ${texts()}",
            texts().none { it.startsWith("saved ") && it.contains("with sound") }
        )
    }

    fun anExactCutThatKeptTheSoundSaysSo() {
        val activity = screen()
        activity.trimMp4Exact = { _, _, _, partial, _, _, onFrame ->
            onFrame(20, 300)
            partial.writeBytes(ByteArray(8))
            Mp4ExactTrimmer.Result(durationMs = 10_000L, videoSamples = 300, audioSamples = 48_000)
        }
        openTrim(activity)
        setSpan("0", "300")
        all(content(), android.widget.CheckBox::class.java).first().isChecked = true

        button("Export MP4").performClick()

        awaitUntil("an exact cut that kept the sound did not say so: ${texts()}") {
            texts().any { it.contains("starts exactly at frame 0") && it.contains("with sound") }
        }
    }

    /**
     * A cut nobody cancelled is not told to stop. The screen hands the trimmer
     * its own stop flag, and a flag left set by an earlier cancelled export
     * would kill this one before it wrote a byte.
     */
    @Test
    fun aCopyCutIsNotToldToStopBeforeAnyoneAsks() {
        val activity = screen()
        var toldToStop: Boolean? = null
        activity.trimMp4 = { _, _, _, partial, cancelled, _ ->
            toldToStop = cancelled()
            partial.writeBytes(ByteArray(8))
            Mp4Trimmer.Result(actualStartMs = 0L, durationMs = 10_000L,
                videoSamples = 300, audioSamples = 0)
        }
        openTrim(activity)
        setSpan("0", "300")

        button("Export MP4").performClick()

        awaitUntil("the saved MP4 was not named: ${texts()}") {
            texts().any { it.startsWith("saved ") && it.contains("300 frames") }
        }
        assertEquals("a fresh cut was told to stop before anyone cancelled",
            false, toldToStop)
    }

    @Test
    fun anExactCutIsNotToldToStopBeforeAnyoneAsks() {
        val activity = screen()
        var toldToStop: Boolean? = null
        activity.trimMp4Exact = { _, _, _, partial, cancelled, _, onFrame ->
            toldToStop = cancelled()
            onFrame(20, 300)
            partial.writeBytes(ByteArray(8))
            Mp4ExactTrimmer.Result(durationMs = 10_000L, videoSamples = 300, audioSamples = 48_000)
        }
        openTrim(activity)
        setSpan("0", "300")
        all(content(), android.widget.CheckBox::class.java).first().isChecked = true

        button("Export MP4").performClick()

        awaitUntil("the exact export did not report its frame: ${texts()}") {
            texts().any { it.contains("starts exactly at frame 0") }
        }
        assertEquals("a fresh exact cut was told to stop before anyone cancelled",
            false, toldToStop)
    }

    /**
     * The other half of the exact export's message. The copy path has both
     * halves of it tested; here the re-encode keeps no sound at all, and the
     * screen must not claim otherwise.
     */
    @Test
    fun anExactCutThatKeptNoSoundDoesNotClaimAny() {
        val activity = screen()
        activity.trimMp4Exact = { _, _, _, partial, _, _, onFrame ->
            onFrame(20, 300)
            partial.writeBytes(ByteArray(8))
            Mp4ExactTrimmer.Result(durationMs = 10_000L, videoSamples = 300, audioSamples = 0)
        }
        openTrim(activity)
        setSpan("0", "300")
        all(content(), android.widget.CheckBox::class.java).first().isChecked = true

        button("Export MP4").performClick()

        awaitUntil("the saved exact cut was not named: ${texts()}") {
            texts().any { it.contains("starts exactly at frame 0") }
        }
        assertTrue(
            "a silent exact cut must not claim to have sound: ${texts()}",
            texts().none { it.contains("starts exactly at frame 0") && it.contains("with sound") }
        )
    }

}
