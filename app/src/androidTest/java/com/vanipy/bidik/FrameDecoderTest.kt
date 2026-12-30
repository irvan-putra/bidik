package com.vanipy.bidik

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * FrameDecoder on a device: the app's single decoder session. Every frame the
 * trim preview, the thumbnail strip, the loop search and the GIF export need
 * goes through here, so this is where the queue, the scaling and the grid
 * extraction are proved.
 */
@RunWith(AndroidJUnit4::class)
class FrameDecoderTest {

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    private fun dir(): File {
        val d = File(context.getExternalFilesDir("mp4-evidence"), "frames")
        d.mkdirs()
        return d
    }

    private fun clip(): File {
        val f = File(dir(), "frames-source.mp4")
        if (!f.exists() || f.length() == 0L) TestClips.avClip(f)
        return f
    }

    /**
     * RetrieverFrameSource is the trim strip's view of the decoder: the
     * class TrimTimeline talks to. It lives in its own file because
     * TrimTimeline.kt has to stay provable on a JVM, and this half needs a
     * real retriever, so this is where it is measured.
     */
    @Test
    fun theTrimStripSourceReadsDurationFramesAndCloses() {
        FrameDecoder.attach(context)
        val source = RetrieverFrameSource(clip())
        try {
            val duration = source.durationMs()
            assertTrue("the strip source read a bad duration: $duration", duration in 1500..2500)
            val frame = source.frameAt(500_000L, 120)
            assertNotNull("the strip source decoded no frame", frame)
            assertTrue("the strip frame was not scaled: ${frame!!.width}", frame.width <= 120)
            frame.recycle()
        } finally {
            source.close()
        }
    }

    @Test
    fun theDurationOfAClipIsReadable() {
        FrameDecoder.attach(context)

        val duration = FrameDecoder.durationMs(clip().absolutePath)

        assertTrue("the duration is wrong: $duration", duration in 1500..2500)
    }

    @Test
    fun aFrameIsDecodedAndScaledToTheWidthAskedFor() {
        FrameDecoder.attach(context)

        val frame = FrameDecoder.frameAt(
            clip().absolutePath, 500_000L, 160, FrameDecoder.PRIORITY_PREVIEW
        )

        assertNotNull("no frame was decoded", frame)
        assertTrue("the frame was not scaled: ${frame!!.width}", frame.width <= 160)
        assertTrue("the frame has no height", frame.height > 0)
    }

    /**
     * The two entry points a broken file reaches before any frame is asked for.
     *
     * A file the extractor will not open has no duration and no grids: the duration answers zero and the
     * grid pass answers null instead of throwing, which is what keeps the trim screen and the loop search
     * alive when a user picks something that turns out not to be a recording. Neither answer had a test
     * that got past the first frame request.
     */
    @Test
    fun aFileThatIsNotAClipHasNoDurationAndNoGrids() {
        FrameDecoder.attach(context)
        val junk = File(dir(), "not-a-clip-at-all.mp4")
        junk.writeBytes(ByteArray(128) { (it % 97).toByte() })

        assertEquals(0L, FrameDecoder.durationMs(junk.absolutePath))
        assertNull(
            "a junk file produced grids",
            FrameDecoder.gridsForAnalysis(
                path = junk.absolutePath,
                gridW = 8,
                gridH = 6,
                maxGrids = 12,
                budgetMs = 5_000L,
                onProgress = { _, _ -> },
                shouldStop = { false }
            )
        )
    }

    /**
     * A clip cut short in the middle of the grid pass.
     *
     * The pass reads the extractor until it runs out of samples, and a file that ends early is the one
     * way to that path that does not need a broken codec: the loop has to end at end-of-input, give
     * back what it has, and let go of the decoder. A truncated recording is a real thing - a phone that
     * ran out of space, a file copied while it was still being written.
     */
    @Test
    fun aTruncatedClipEndsTheGridPassInsteadOfHanging() {
        FrameDecoder.attach(context)
        val whole = File(dir(), "grids-truncate-source.mp4")
        TestClips.avClip(whole)
        val truncated = File(dir(), "grids-truncated.mp4")
        truncated.writeBytes(whole.readBytes().copyOf(3_000))

        val grids = FrameDecoder.gridsForAnalysis(
            path = truncated.absolutePath,
            gridW = 8,
            gridH = 6,
            maxGrids = 12,
            budgetMs = 10_000L,
            onProgress = { _, _ -> },
            shouldStop = { false }
        )

        assertTrue(
            "a truncated clip produced a full pass: ${grids?.size}",
            grids == null || grids.size < 12
        )
    }

    /**
     * A clip with sound and no picture: a voice memo, or a screen recording of silence.
     *
     * Nothing in the suite could hand the decoder a file with no video track before this, because both
     * clip builders carry one. The grid pass has to answer null - there is nothing to decode - while the
     * duration is still a real duration, so a caller can tell "no picture" from "not a file".
     */
    @Test
    fun anAudioOnlyClipHasNoVideoTrackToDecode() {
        FrameDecoder.attach(context)
        val audioOnly = File(dir(), "audio-only.mp4")
        TestClips.audioOnly(audioOnly)

        assertTrue(
            "an audio-only clip has no duration",
            FrameDecoder.durationMs(audioOnly.absolutePath) > 0L
        )
        assertNull(
            "an audio-only clip produced grids",
            FrameDecoder.gridsForAnalysis(
                path = audioOnly.absolutePath,
                gridW = 8,
                gridH = 6,
                maxGrids = 12,
                budgetMs = 10_000L,
                onProgress = { _, _ -> },
                shouldStop = { false }
            )
        )
        assertNull(
            "an audio-only clip produced a frame",
            FrameDecoder.frameAt(audioOnly.absolutePath, 0L, 160, FrameDecoder.PRIORITY_STRIP)
        )
    }

    /**
     * The broken window still does its job: a real decode failure makes the next requests cheap.
     *
     * A junk file cannot be opened at all, which is a hard failure, so the window arms and the very next
     * request - for a clip that would otherwise decode - is refused without touching the file. Once the
     * window passes, the same clip decodes again. This test fails if the window is ever disarmed.
     */
    @Test
    fun aDecodeFailureStillMakesTheNextRequestsCheap() {
        FrameDecoder.attach(context)
        // A good decode first: it clears any window an earlier test left armed, so what follows is this
        // test's own doing rather than the class's history.
        assertNotNull(
            "the real clip did not decode",
            FrameDecoder.frameAt(clip().absolutePath, 0L, 160, FrameDecoder.PRIORITY_STRIP)
        )
        val junk = File(dir(), "window-junk.mp4")
        junk.writeBytes(ByteArray(96) { (it % 61).toByte() })

        assertNull(FrameDecoder.frameAt(junk.absolutePath, 0L, 160, FrameDecoder.PRIORITY_STRIP))
        assertNull(
            "a hard decode failure did not arm the window: the next request reached the decoder",
            FrameDecoder.frameAt(clip().absolutePath, 0L, 160, FrameDecoder.PRIORITY_STRIP)
        )
        Thread.sleep(3_500)
        assertNotNull(
            "the decoder did not recover once the window passed",
            FrameDecoder.frameAt(clip().absolutePath, 0L, 160, FrameDecoder.PRIORITY_STRIP)
        )
    }

    /**
     * A clip with no video track is not a failure, and must not stop the next video from decoding.
     *
     * This is the user-visible half of the same window: before this, asking a voice memo for a frame armed
     * the window, and the next video the user opened was refused for three seconds. The first decode in
     * this test clears the window so the second is the only thing that can arm it.
     */
    @Test
    fun aClipWithNoVideoDoesNotStopTheNextVideoFromDecoding() {
        FrameDecoder.attach(context)
        assertNotNull(
            "the real clip did not decode",
            FrameDecoder.frameAt(clip().absolutePath, 0L, 160, FrameDecoder.PRIORITY_STRIP)
        )
        val audioOnly = File(dir(), "window-audio-only.mp4")
        TestClips.audioOnly(audioOnly)

        assertNull(FrameDecoder.frameAt(audioOnly.absolutePath, 0L, 160, FrameDecoder.PRIORITY_STRIP))
        assertNotNull(
            "a file with no video track stopped the next video from decoding",
            FrameDecoder.frameAt(clip().absolutePath, 0L, 160, FrameDecoder.PRIORITY_STRIP)
        )
    }

    /**
     * A file with no video track answers a duration and no frame, and neither is a decoder fault.
     *
     * The duration is asked first, so the file is opened by that call and the decoder's own answer about
     * whether it carries video is read from this file rather than left over from the clip before it. The
     * frame request that follows is the case the window is not for: a file with no picture is not a broken
     * decoder, and the video the user opens next has to decode straight away.
     */
    @Test
    fun aClipWithNoVideoAnswersADurationAndNoFrame() {
        FrameDecoder.attach(context)
        assertNotNull(
            "the real clip did not decode",
            FrameDecoder.frameAt(clip().absolutePath, 0L, 160, FrameDecoder.PRIORITY_STRIP)
        )
        val audioOnly = File(dir(), "duration-no-video.mp4")
        TestClips.audioOnly(audioOnly)

        assertTrue(
            "a file with no video track did not report a duration",
            FrameDecoder.durationMs(audioOnly.absolutePath) > 0L
        )
        assertNull(
            "a file with no video track produced a frame",
            FrameDecoder.frameAt(audioOnly.absolutePath, 0L, 160, FrameDecoder.PRIORITY_STRIP)
        )
        assertNotNull(
            "a file with no video track stopped the next video from decoding",
            FrameDecoder.frameAt(clip().absolutePath, 0L, 160, FrameDecoder.PRIORITY_STRIP)
        )
    }

    /** The top-level box types of an MP4, in the order they appear in the file. */
    private fun topLevelBoxes(file: File): List<String> {
        val bytes = file.readBytes()
        val out = ArrayList<String>()
        var pos = 0
        fun u32(at: Int): Long =
            ((bytes[at].toLong() and 0xFF) shl 24) or
                ((bytes[at + 1].toLong() and 0xFF) shl 16) or
                ((bytes[at + 2].toLong() and 0xFF) shl 8) or
                (bytes[at + 3].toLong() and 0xFF)
        while (pos + 8 <= bytes.size) {
            var size = u32(pos)
            val type = String(bytes, pos + 4, 4, Charsets.ISO_8859_1)
            out.add(type)
            if (size == 1L) {
                if (pos + 16 > bytes.size) break
                size = 0
                for (i in 8 until 16) size = (size shl 8) or (bytes[pos + i].toLong() and 0xFF)
            }
            if (size < 8L) break
            pos += size.toInt()
        }
        return out
    }

    /**
     * Where the index sits in a clip this suite builds, as the clips measure it.
     *
     * The construction used for a clip whose media data is gone - keep the head, lose the tail - only means
     * anything if the index is in the head and the media data is in the tail. This asserts the layout that
     * construction depends on: ftyp first, exactly one moov, the moov before the mdat, and not fragmented.
     * The order is asserted as it was measured ([ftyp, moov, free, mdat]), not as an encoder is assumed to
     * write it. If a future encoder moves the index, this says so instead of leaving that construction
     * quietly testing nothing.
     */
    @Test
    fun aBuiltClipCarriesItsIndexBeforeTheMediaData() {
        val boxes = topLevelBoxes(clip())

        assertEquals("the first box is not ftyp: $boxes", "ftyp", boxes.first())
        assertEquals("the clip is fragmented: $boxes", 0, boxes.count { it == "moof" })
        assertEquals("more than one index: $boxes", 1, boxes.count { it == "moov" })
        val index = boxes.indexOf("moov")
        val media = boxes.indexOf("mdat")
        assertTrue("the clip has no media data: $boxes", media >= 0)
        assertTrue("the index is not before the media data: $boxes", index < media)
    }

    @Test
    fun theClipIsReducedToGridsForTheLoopSearch() {
        FrameDecoder.attach(context)
        val seen = ArrayList<Int>()

        val grids = FrameDecoder.gridsForAnalysis(
            path = clip().absolutePath,
            gridW = 8,
            gridH = 6,
            maxGrids = 12,
            budgetMs = 20_000L,
            onProgress = { _, total -> seen.add(total) },
            shouldStop = { false }
        )

        assertNotNull("no grids came back", grids)
        assertTrue("no grids were produced", grids!!.isNotEmpty())
        assertTrue("a grid is not the size asked for", grids.first().luma.size == 8 * 6)
        assertTrue("grid times do not run forward", grids.last().timeMs >= grids.first().timeMs)
        assertTrue("progress was never reported", seen.isNotEmpty())
    }

    @Test
    fun aStopRequestEndsTheGridExtraction() {
        FrameDecoder.attach(context)

        val grids = FrameDecoder.gridsForAnalysis(
            path = clip().absolutePath,
            gridW = 8,
            gridH = 6,
            maxGrids = 12,
            budgetMs = 20_000L,
            onProgress = { _, _ -> },
            shouldStop = { true }
        )

        assertTrue("a stopped extraction ran to completion: ${grids?.size}", (grids?.size ?: 0) < 12)
    }
}
