package com.vanipy.bidik

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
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
 * The trim screen's picture: scrubbing the strip moves the frame fields and
 * asks for the frame at that point, and a clip whose duration cannot be read
 * says so instead of showing an empty strip.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MainActivityTrimPreviewTest {

    private class FakeFrames(private val durationMs: Long) : FrameSource {
        var closed = false
        override fun durationMs(): Long = durationMs
        override fun frameAt(timeUs: Long, maxWidthPx: Int): Bitmap {
            val bitmap = Bitmap.createBitmap(64, 36, Bitmap.Config.ARGB_8888)
            Canvas(bitmap).drawColor(Color.DKGRAY)
            return bitmap
        }

        override fun close() {
            closed = true
        }
    }

    private fun recording(): File {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val dir = File(app.filesDir, "recordings").apply { mkdirs() }
        return File(dir, "take.mp4").apply { writeBytes(ByteArray(64)) }
    }

    private fun screen(): MainActivity =
        Robolectric.buildActivity(MainActivity::class.java).setup().get().apply {
            workDispatcher = kotlinx.coroutines.Dispatchers.Unconfined
            seamGrid = { _, _ -> ByteArray(LoopAnalyzer.GRID_W * LoopAnalyzer.GRID_H) { 7 } }
            syncPoints = { LongArray(0) }
            analysisGrids = { _, _, _ -> null }
        }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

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

    /**
     * The fields are the other way to move the handles, and the picture has to
     * follow them: after two frame numbers are left in the fields, the preview
     * is asked for a time other than the first frame.
     */
    @Test
    fun frameNumbersLeftInTheFieldsMoveTheHandlesAndThePicture() {
        val activity = screen()
        val asked = mutableListOf<Long>()
        activity.trimFrameSource = { FakeFrames(20_000L) }
        activity.previewFrame = { _, timeMs, _ ->
            asked.add(timeMs)
            Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
        }
        activity.showTrimExport(recording())
        idle()
        val fields = all(content(), EditText::class.java)
        assertTrue("the trim screen has no frame fields", fields.size >= 2)
        val before = asked.size

        fields[0].setText("10")
        fields[1].setText("100")
        fields[1].requestFocus()
        fields[1].clearFocus()

        // The preview decode runs on its own single-thread executor, so the
        // request for the frame lands after the fields are set, not during.
        // Drain and look again, bounded: one idle() is a race, not a wait.
        val waitedBy = System.currentTimeMillis() + 2_000
        while (!asked.drop(before).any { it > 0L } && System.currentTimeMillis() < waitedBy) {
            idle()
            Thread.sleep(5)
        }
        idle()

        assertTrue("the frame fields were emptied",
            fields[0].text.toString().isNotEmpty() && fields[1].text.toString().isNotEmpty())
        assertTrue("the picture did not follow the frame numbers: $asked",
            asked.drop(before).any { it > 0L })
    }

    /**
     * A frame the decoder could not produce. Nothing is drawn, and the picture
     * that was there stays - a null frame is not an instruction to clear it.
     */
    @Test
    fun aFrameTheDecoderCannotProduceLeavesThePictureAlone() {
        val activity = screen()
        val calls = java.util.concurrent.atomic.AtomicInteger(0)
        activity.trimFrameSource = { FakeFrames(20_000L) }
        activity.previewFrame = { _, _, _ ->
            calls.incrementAndGet()
            null
        }
        activity.showTrimExport(recording())
        idle()
        val fields = all(content(), EditText::class.java)
        fields[0].setText("10")
        fields[1].setText("100")
        fields[1].requestFocus()
        fields[1].clearFocus()

        val waitedBy = System.currentTimeMillis() + 2_000
        while (calls.get() == 0 && System.currentTimeMillis() < waitedBy) {
            idle()
            Thread.sleep(5)
        }
        idle()

        assertTrue("the preview was never asked for a frame", calls.get() > 0)
        val preview = activity.trimDialogViews!!.first
        assertEquals("a frame that never came back was drawn anyway",
            null, preview.drawable)
    }

    /**
     * A frame for a request the screen has already replaced. The picture has to
     * come from the newest request, not from the one that happened to finish
     * last: a decode that was overtaken while a person typed must not paint
     * over the frame they are looking at.
     *
     * The first decode finishes and posts its result to the main looper; the
     * second request is issued before that looper is drained, so the first
     * result arrives for a request that is no longer the current one - the same
     * order a fast typist produces, without depending on thread timing.
     */
    @Test
    fun aFrameForARequestTheScreenHasReplacedIsNotDrawn() {
        val activity = screen()
        val calls = java.util.concurrent.atomic.AtomicInteger(0)
        activity.trimFrameSource = { FakeFrames(20_000L) }
        activity.previewFrame = { _, _, _ ->
            // The width says which request made it.
            Bitmap.createBitmap(8 + calls.incrementAndGet(), 8, Bitmap.Config.ARGB_8888)
        }
        activity.showTrimExport(recording())
        idle()
        val fields = all(content(), EditText::class.java)
        fields[0].setText("10")
        fields[1].setText("100")
        fields[1].requestFocus()
        fields[1].clearFocus()

        val decodedBy = System.currentTimeMillis() + 2_000
        while (calls.get() == 0 && System.currentTimeMillis() < decodedBy) Thread.sleep(5)
        val firstRequest = calls.get()
        assertTrue("the first frame was never decoded", firstRequest > 0)

        // A second request, issued while the first result is still only posted.
        fields[1].setText("200")
        fields[1].requestFocus()
        fields[1].clearFocus()

        val preview = activity.trimDialogViews!!.first
        val waitedBy = System.currentTimeMillis() + 3_000
        var width = 0
        while (System.currentTimeMillis() < waitedBy) {
            idle()
            width = preview.drawable?.intrinsicWidth ?: 0
            if (width == 8 + calls.get() && calls.get() > firstRequest) break
            Thread.sleep(5)
        }
        assertTrue("the second request was never made", calls.get() > firstRequest)
        assertEquals("the picture did not come from the latest request",
            8 + calls.get(), width)
    }

    @Test
    fun scrubbingTheStripMovesTheFieldsAndAsksForThatFrame() {
        val activity = screen()
        val asked = mutableListOf<Long>()
        activity.trimFrameSource = { FakeFrames(10_000L) }
        activity.previewFrame = { _, timeMs, _ ->
            asked.add(timeMs)
            Bitmap.createBitmap(64, 36, Bitmap.Config.ARGB_8888)
        }

        activity.showTrimExport(recording())
        idle()
        val timeline = all(content(), TrimTimelineView::class.java).first()
        timeline.layout(0, 0, 600, 56)
        val at = SystemClock.uptimeMillis()
        timeline.dispatchTouchEvent(MotionEvent.obtain(at, at, MotionEvent.ACTION_DOWN, 300f, 28f, 0))
        timeline.dispatchTouchEvent(MotionEvent.obtain(at, at + 20, MotionEvent.ACTION_MOVE, 320f, 28f, 0))
        idle()

        val fields = all(content(), EditText::class.java)
        assertTrue("the scrub left the frame fields empty: ${fields.map { it.text }}",
            fields.all { it.text.toString().toLongOrNull() != null })
        assertTrue("the scrub asked for no frame at all: $asked", asked.isNotEmpty())
    }

    @Test
    fun aClipWhoseFramesCannotBeReadSaysSoAndHidesTheStrip() {
        val activity = screen()
        val frames = FakeFrames(0L)
        var searched = false
        activity.trimFrameSource = { frames }
        activity.analysisGrids = { _, _, _ ->
            searched = true
            null
        }

        activity.showTrimExport(recording())
        idle()

        assertTrue("the screen did not say the frames were unreadable: ${texts()}",
            texts().any { it.contains("could not read this recording's frames") })
        assertTrue("the loop search ran on a clip with no readable frames", !searched)
        val buttons = all(content(), android.widget.Button::class.java).map { it.text.toString() }
        assertTrue("the screen still offered a skip button for a search that cannot run: $buttons",
            buttons.none { it == "Skip search" })
        val timeline = all(content(), TrimTimelineView::class.java).first()
        assertEquals("the strip was left showing for a clip with no frames",
            View.GONE, timeline.visibility)
        assertTrue("the frame source was left open", frames.closed)
    }

    @Test
    fun aClipWithFramesStillOffersTheSearchControls() {
        val activity = screen()
        activity.trimFrameSource = { FakeFrames(10_000L) }

        activity.showTrimExport(recording())
        idle()

        val buttons = all(content(), android.widget.Button::class.java).map { it.text.toString() }
        assertTrue("the skip control is missing for a clip that can be searched: $buttons",
            buttons.any { it == "Skip search" })
    }

    @Test
    fun scrubbingAfterTheScreenClosedDoesNotBreak() {
        val activity = screen()
        activity.trimFrameSource = { FakeFrames(10_000L) }
        activity.previewFrame = { _, _, _ -> Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888) }
        activity.showTrimExport(recording())
        idle()
        val timeline = all(content(), TrimTimelineView::class.java).first()
        timeline.layout(0, 0, 600, 56)

        ShadowAlertDialog.getLatestAlertDialog()!!.dismiss()
        idle()
        // The strip can still be touched while the dialog is going away; the
        // preview decoder is already shut down, and that must not throw.
        val at = SystemClock.uptimeMillis()
        timeline.dispatchTouchEvent(MotionEvent.obtain(at, at, MotionEvent.ACTION_DOWN, 100f, 28f, 0))
        timeline.dispatchTouchEvent(MotionEvent.obtain(at, at + 20, MotionEvent.ACTION_MOVE, 120f, 28f, 0))
        idle()
    }

    @Test
    fun typingAFrameAndLeavingTheFieldMovesTheHandles() {
        val activity = screen()
        activity.trimFrameSource = { FakeFrames(10_000L) }
        activity.previewFrame = { _, _, _ -> Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888) }
        activity.showTrimExport(recording())
        idle()
        val fields = all(content(), EditText::class.java)
        fields[0].setText("10")
        fields[1].setText("40")

        fields[0].requestFocus()
        fields[0].clearFocus()
        idle()

        assertEquals("the typed frame was replaced", "10", fields[0].text.toString())
        assertEquals("the typed frame was replaced", "40", fields[1].text.toString())
    }

    @Test
    fun thePreviewShowsTheFirstFrameWhenTheScreenOpens() {
        val activity = screen()
        val asked = mutableListOf<Long>()
        activity.trimFrameSource = { FakeFrames(10_000L) }
        activity.previewFrame = { _, timeMs, _ ->
            asked.add(timeMs)
            Bitmap.createBitmap(64, 36, Bitmap.Config.ARGB_8888)
        }

        activity.showTrimExport(recording())
        idle()

        assertNotNull("the preview never asked for a frame", asked.firstOrNull())
        assertEquals("the screen did not open on the first frame", 0L, asked.first())
    }

    /**
     * The trim dialog's own views, kept where the on-device test can find them.
     *
     * The emulator's accessibility tree cannot reach the dialog's custom views, so
     * the screen publishes the pair when the dialog opens and clears it when the
     * dialog dismisses. This is that pair being there, and being the dialog's.
     */
    @Test
    fun theTrimDialogPublishesItsViewsAndClearsThemWhenItCloses() {
        val activity = screen()
        activity.trimFrameSource = { FakeFrames(10_000L) }
        activity.previewFrame = { _, _, _ ->
            Bitmap.createBitmap(64, 36, Bitmap.Config.ARGB_8888)
        }

        activity.showTrimExport(recording())
        idle()

        val published = activity.trimDialogViews
        assertNotNull("the trim dialog published no views for the device test", published)
        val timeline = all(content(), TrimTimelineView::class.java).first()
        val previews = all(content(), android.widget.ImageView::class.java)
        assertTrue("the published timeline is not the dialog's",
            previews.isNotEmpty() && published!!.second === timeline)
        val pair = published!!
        assertTrue("the published preview is not one of the dialog's",
            previews.any { it === pair.first })

        ShadowAlertDialog.getLatestAlertDialog()!!.dismiss()
        idle()
        org.junit.Assert.assertNull(
            "the trim dialog kept its views after closing", activity.trimDialogViews
        )
    }
}
