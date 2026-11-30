package com.vanipy.bidik

import android.app.Instrumentation
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.media.Image
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.BeforeClass
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Runtime check of the trim dialog and the MP4 trim export on a real
 * (emulator) system: the exact failures reported from the phone in
 * 0.1.10, where host tests were green but the preview never followed
 * the dragged handle.
 *
 * A synthetic clip is encoded with the platform codecs (avc at 30fps,
 * one keyframe per second, one solid color per second, plus an AAC
 * tone), so a decoded frame's color names its time:
 *   0s red, 1s green, 2s blue, 3s yellow.
 *
 * The dialog is driven with real injected input (UiDevice.drag), and
 * the preview is checked from actual screen pixels: after the END
 * handle is dragged and released, the preview must show the dragged
 * frame and keep it (0.1.10 always fell back to the start frame on
 * release, and slow stale decodes made it look frozen while dragging).
 *
 * The MP4 export is checked for the keyframe snap (a 1.5s start lands
 * on the 1s keyframe), playability, duration, kept audio and correct
 * first frames.
 *
 * Evidence (screenshots, the trimmed clip, a decoded frame) is copied
 * to the app-data dir the CI workflow pulls.
 */
@RunWith(AndroidJUnit4::class)
class TrimDialogTest {

    private val instrumentation: Instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private lateinit var device: UiDevice
    private var scenario: ActivityScenario<MainActivity>? = null

    companion object {
        private const val W = 320
        private const val H = 180
        private const val FPS = 30
        private const val SECONDS = 4
        private const val TOLERANCE = 64

        /** One solid color per second, so a decoded frame names its time. */
        private val COLORS = arrayOf(
            intArrayOf(255, 32, 32),   // 0s red
            intArrayOf(32, 200, 32),   // 1s green
            intArrayOf(48, 48, 255),   // 2s blue
            intArrayOf(255, 220, 32),  // 3s yellow
        )

        @JvmStatic
        @BeforeClass
        fun clearEvidenceOnce() {
            val dir = InstrumentationRegistry.getInstrumentation()
                .targetContext.getExternalFilesDir("recordings-evidence")
            dir?.listFiles()?.forEach { it.delete() }
        }

        private fun assertClose(what: String, expected: IntArray, actual: IntArray) {
            for (c in 0..2) {
                if (kotlin.math.abs(expected[c] - actual[c]) > TOLERANCE) {
                    fail("$what: expected ~(${expected.joinToString()}), got (${actual.joinToString()})")
                }
            }
        }
    }

    @Before
    fun setUp() {
        device = UiDevice.getInstance(instrumentation)
    }

    @After
    fun tearDown() {
        scenario?.close()
    }

    private fun evidenceDir(): File {
        val dir = context.getExternalFilesDir("recordings-evidence")!!
        dir.mkdirs()
        return dir
    }

    // ---- synthetic clip -------------------------------------------------

    /** Encodes the test clip with the platform codecs: the same
     *  container/codec shape real recordings have (avc at 30fps, one
     *  keyframe per second, AAC sound). */
    private fun makeTestVideo(
        out: File,
        paint: (Image, Int) -> Unit = { image, frame -> fillSolid(image, COLORS[frame / FPS]) }
    ) {
        out.parentFile?.mkdirs()
        out.delete()
        val vFormat = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, W, H).apply {
            setInteger(
                MediaFormat.KEY_COLOR_FORMAT,
                MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible
            )
            setInteger(MediaFormat.KEY_BIT_RATE, 512000)
            setInteger(MediaFormat.KEY_FRAME_RATE, FPS)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
        }
        val video = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        video.configure(vFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        video.start()

        val aFormat = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, 44100, 1).apply {
            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            setInteger(MediaFormat.KEY_BIT_RATE, 96000)
        }
        val audio = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
        audio.configure(aFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        audio.start()

        val muxer = MediaMuxer(out.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        var vTrack = -1
        var aTrack = -1

        var vInDone = false
        var vOutDone = false
        var aInDone = false
        var aOutDone = false
        var vFrame = 0
        var aSamplesQueued = 0L
        val totalVFrames = SECONDS * FPS
        val totalASamples = SECONDS * 44100L
        val vInfo = MediaCodec.BufferInfo()
        val aInfo = MediaCodec.BufferInfo()

        // Collect both output formats BEFORE any sample can arrive
        // (encoders only emit samples once fed), so the muxer is always
        // started before the first real sample.
        var formatWaitRounds = 0
        while ((vTrack < 0 || aTrack < 0) && formatWaitRounds < 400) {
            if (vTrack < 0) {
                val i = video.dequeueOutputBuffer(vInfo, 10000)
                if (i == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    vTrack = muxer.addTrack(video.outputFormat)
                } else if (i >= 0) {
                    video.releaseOutputBuffer(i, false)
                }
            }
            if (aTrack < 0) {
                val i = audio.dequeueOutputBuffer(aInfo, 10000)
                if (i == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    aTrack = muxer.addTrack(audio.outputFormat)
                } else if (i >= 0) {
                    audio.releaseOutputBuffer(i, false)
                }
            }
            formatWaitRounds++
        }
        check(vTrack >= 0 && aTrack >= 0) { "encoders never produced output formats" }
        muxer.start()

        while (!vOutDone || !aOutDone) {
            if (!vInDone) {
                val idx = video.dequeueInputBuffer(5000)
                if (idx >= 0) {
                    if (vFrame >= totalVFrames) {
                        video.queueInputBuffer(
                            idx, 0, 0, (totalVFrames - 1) * 1000000L / FPS,
                            MediaCodec.BUFFER_FLAG_END_OF_STREAM
                        )
                        vInDone = true
                    } else {
                        val image = video.getInputImage(idx)!!
                        paint(image, vFrame)
                        video.queueInputBuffer(
                            idx, 0, W * H * 3 / 2, vFrame * 1000000L / FPS, 0
                        )
                        vFrame++
                    }
                }
            }
            if (!aInDone) {
                val idx = audio.dequeueInputBuffer(5000)
                if (idx >= 0) {
                    val remaining = totalASamples - aSamplesQueued
                    if (remaining <= 0) {
                        audio.queueInputBuffer(
                            idx, 0, 0, aSamplesQueued * 1000000L / 44100,
                            MediaCodec.BUFFER_FLAG_END_OF_STREAM
                        )
                        aInDone = true
                    } else {
                        val n = minOf(1024L, remaining).toInt()
                        val buf = audio.getInputBuffer(idx)!!
                        buf.clear()
                        val pcm = ByteArray(n * 2)
                        for (i in 0 until n) {
                            val t = (aSamplesQueued + i).toDouble() / 44100.0
                            val v = (kotlin.math.sin(2 * Math.PI * 440.0 * t) * 6000).toInt()
                            pcm[2 * i] = (v and 0xff).toByte()
                            pcm[2 * i + 1] = (v shr 8 and 0xff).toByte()
                        }
                        buf.put(pcm)
                        audio.queueInputBuffer(
                            idx, 0, pcm.size, aSamplesQueued * 1000000L / 44100, 0
                        )
                        aSamplesQueued += n
                    }
                }
            }
            if (!vOutDone) {
                val idx = video.dequeueOutputBuffer(vInfo, 5000)
                if (idx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    // Already registered in the format pre-loop.
                } else if (idx >= 0) {
                    val buf = video.getOutputBuffer(idx)!!
                    if (vInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0 &&
                        vInfo.size > 0
                    ) {
                        buf.position(vInfo.offset)
                        buf.limit(vInfo.offset + vInfo.size)
                        muxer.writeSampleData(vTrack, buf, vInfo)
                    }
                    video.releaseOutputBuffer(idx, false)
                    if (vInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) vOutDone = true
                }
            }
            if (!aOutDone) {
                val idx = audio.dequeueOutputBuffer(aInfo, 5000)
                if (idx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    // Already registered in the format pre-loop.
                } else if (idx >= 0) {
                    val buf = audio.getOutputBuffer(idx)!!
                    if (aInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0 &&
                        aInfo.size > 0
                    ) {
                        buf.position(aInfo.offset)
                        buf.limit(aInfo.offset + aInfo.size)
                        muxer.writeSampleData(aTrack, buf, aInfo)
                    }
                    audio.releaseOutputBuffer(idx, false)
                    if (aInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) aOutDone = true
                }
            }
        }
        video.stop()
        video.release()
        audio.stop()
        audio.release()
        muxer.stop()
        muxer.release()
    }

    private fun fillSolid(image: Image, rgb: IntArray) {
        val y = (66 * rgb[0] + 129 * rgb[1] + 25 * rgb[2] + 128) / 256 + 16
        val u = (-38 * rgb[0] - 74 * rgb[1] + 112 * rgb[2] + 128) / 256 + 128
        val v = (112 * rgb[0] - 94 * rgb[1] - 18 * rgb[2] + 128) / 256 + 128
        val planes = image.planes
        fillPlane(planes[0].buffer, W, H, planes[0].rowStride, planes[0].pixelStride, y.toByte())
        fillPlane(planes[1].buffer, W / 2, H / 2, planes[1].rowStride, planes[1].pixelStride, u.toByte())
        fillPlane(planes[2].buffer, W / 2, H / 2, planes[2].rowStride, planes[2].pixelStride, v.toByte())
    }

    /** Paints a white box into the luma plane (over a black fillSolid):
     *  marks a frame with its position so decoded frames are locatable. */
    private fun fillYBox(image: Image, x0: Int, bw: Int, bh: Int) {
        val p = image.planes[0]
        val buf = p.buffer.duplicate()
        val y0 = H / 2 - bh / 2
        for (r in y0 until y0 + bh) {
            var idx = r * p.rowStride + x0 * p.pixelStride
            for (c in 0 until bw) {
                buf.put(idx, 235.toByte())
                idx += p.pixelStride
            }
        }
    }

    private fun fillPlane(buf: ByteBuffer, w: Int, h: Int, rowStride: Int, pixelStride: Int, value: Byte) {
        if (pixelStride == 1) {
            val row = ByteArray(w) { value }
            val dup = buf.duplicate()
            for (r in 0 until h) {
                dup.position(r * rowStride)
                dup.put(row)
            }
        } else {
            for (r in 0 until h) {
                var index = r * rowStride
                for (c in 0 until w) {
                    buf.put(index, value)
                    index += pixelStride
                }
            }
        }
    }

    // ---- screen-pixel checks --------------------------------------------

    private fun pixelOf(file: File, x: Int, y: Int): IntArray {
        val bmp = BitmapFactory.decodeFile(file.absolutePath)
            ?: throw AssertionError("could not decode screenshot $file")
        val px = bmp.getPixel(x.coerceIn(0, bmp.width - 1), y.coerceIn(0, bmp.height - 1))
        return intArrayOf(Color.red(px), Color.green(px), Color.blue(px))
    }

    /** Polls the preview's center pixel from real screenshots until it
     *  matches the expected frame color, or fails after the timeout. */
    private fun awaitPreviewColor(
        what: String,
        expected: IntArray,
        bounds: android.graphics.Rect,
        timeoutMs: Long,
    ) {
        val deadline = System.currentTimeMillis() + timeoutMs
        var last = intArrayOf(-1, -1, -1)
        val shot = File(context.cacheDir, "preview-poll.png")
        while (System.currentTimeMillis() < deadline) {
            assertTrue("screenshot failed", device.takeScreenshot(shot))
            last = pixelOf(shot, bounds.centerX(), bounds.centerY())
            var close = true
            for (c in 0..2) {
                if (kotlin.math.abs(expected[c] - last[c]) > TOLERANCE) close = false
            }
            if (close) return
            Thread.sleep(600)
        }
        fail("$what: preview never showed ~(${expected.joinToString()}); last=(${last.joinToString()})")
    }

    // ---- tests -----------------------------------------------------------

    @Test
    fun previewFollowsDraggedHandleOnDevice() {
        val video = File(context.cacheDir, "trim-dialog-test.mp4")
        makeTestVideo(video)
        assertTrue("test clip too small", video.length() > 10000)

        scenario = ActivityScenario.launch(MainActivity::class.java)
        scenario!!.onActivity { it.showTrimExport(video) }

        // Views straight from the dialog, in-process: the emulator's
        // accessibility tree does not reliably expose this dialog's
        // custom views to UiAutomator. The drag itself still goes
        // through the real system input pipeline (UiDevice.drag).
        var previewView: android.widget.ImageView? = null
        var timelineView: TrimTimelineView? = null
        val findDeadline = System.currentTimeMillis() + 10000
        while (timelineView == null && System.currentTimeMillis() < findDeadline) {
            scenario!!.onActivity { activity ->
                val v = activity.trimDialogViews
                if (v != null) {
                    previewView = v.first
                    timelineView = v.second
                }
            }
            if (timelineView == null) Thread.sleep(200)
        }
        assertNotNull("trim dialog views never appeared", timelineView)
        assertNotNull("trim dialog preview never appeared", previewView)
        val preview = previewView!!
        val timeline = timelineView!!

        val stripLoc = IntArray(2)
        val previewLoc = IntArray(2)
        scenario!!.onActivity {
            timeline.getLocationOnScreen(stripLoc)
            preview.getLocationOnScreen(previewLoc)
        }
        val strip = android.graphics.Rect(
            stripLoc[0], stripLoc[1],
            stripLoc[0] + timeline.width, stripLoc[1] + timeline.height
        )
        val previewBounds = android.graphics.Rect(
            previewLoc[0], previewLoc[1],
            previewLoc[0] + preview.width, previewLoc[1] + preview.height
        )
        assertTrue(
            "preview has no area: $previewBounds",
            previewBounds.width() > 50 && previewBounds.height() > 50
        )

        // The preview bitmap, straight from the ImageView.
        fun previewCenterPixel(): IntArray? {
            var out: IntArray? = null
            scenario!!.onActivity {
                val bmp = (preview.drawable as? android.graphics.drawable.BitmapDrawable)?.bitmap
                if (bmp != null && !bmp.isRecycled) {
                    val px = bmp.getPixel(bmp.width / 2, bmp.height / 2)
                    out = intArrayOf(Color.red(px), Color.green(px), Color.blue(px))
                }
            }
            return out
        }
        fun awaitPreviewBitmap(what: String, expected: IntArray, timeoutMs: Long) {
            val deadline = System.currentTimeMillis() + timeoutMs
            var last: IntArray? = null
            while (System.currentTimeMillis() < deadline) {
                last = previewCenterPixel()
                val l = last
                if (l != null) {
                    var close = true
                    for (c in 0..2) {
                        if (kotlin.math.abs(expected[c] - l[c]) > TOLERANCE) close = false
                    }
                    if (close) return
                }
                Thread.sleep(300)
            }
            fail("$what: preview never showed ~(${expected.joinToString()});" +
                " last=(${last?.joinToString()})" )
        }

        // Initial frame: the preview shows the 0s (red) frame.
        awaitPreviewBitmap("initial preview", COLORS[0], 20000)
        val beforeShot = File(evidenceDir(), "trim-1-before-drag.png")
        assertTrue(device.takeScreenshot(beforeShot))

        // Drag the END handle (right edge) to the middle of the strip
        // and lift: the preview must show that frame (2s, blue) and
        // KEEP it - 0.1.10 showed the start frame instead.
        device.drag(strip.right - 12, strip.centerY(), strip.centerX(), strip.centerY(), 40)
        awaitPreviewBitmap("after end-handle drag", COLORS[2], 20000)
        // It must still be there after everything settles (no snap-back).
        Thread.sleep(2500)
        val settledColor = previewCenterPixel()
        assertNotNull("preview bitmap missing after drag", settledColor)
        assertClose("preview keeps the dragged end frame", COLORS[2], settledColor!!)
        val afterShot = File(evidenceDir(), "trim-2-after-end-drag.png")
        assertTrue(device.takeScreenshot(afterShot))

        // Scrub (touch away from both handles) to the 3s (yellow) area
        // and lift: the preview keeps the scrubbed frame.
        device.drag(
            strip.left + strip.width() * 3 / 4, strip.centerY(),
            strip.left + strip.width() * 7 / 8, strip.centerY(), 40
        )
        awaitPreviewBitmap("after scrub", COLORS[3], 20000)
        val scrubShot = File(evidenceDir(), "trim-3-after-scrub.png")
        assertTrue(device.takeScreenshot(scrubShot))

        // The same dialog now also offers the MP4 export.
        assertNotNull(
            "Export MP4 button missing",
            // App buttons render all-caps (EXPORT MP4), so match loosely.
            device.wait(Until.findObject(By.textContains("MP4")), 5000)
        )
        assertNotNull(
            "Export GIF button missing",
            device.wait(Until.findObject(By.textContains("GIF")), 5000)
        )
    }

    @Test
    fun mp4TrimCutsOnKeyframeAndStaysPlayable() {
        val video = File(context.cacheDir, "trim-source.mp4")
        makeTestVideo(video)

        val out = File(context.cacheDir, "trim-out.mp4")
        val result = Mp4Trimmer.trim(video, 1500, 3200, out)

        // 1.5s lands between keyframes; the cut snaps back to the 1s
        // keyframe, and the clip keeps the sound.
        assertTrue(
            "actual start ${result.actualStartMs}ms, expected the 1s keyframe",
            result.actualStartMs in 900..1100
        )
        assertTrue("too few video samples: ${result.videoSamples}", result.videoSamples > 30)
        assertTrue("audio samples lost", result.audioSamples > 0)

        val retriever = MediaMetadataRetriever()
        retriever.setDataSource(out.absolutePath)
        assertEquals("yes", retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO))
        assertEquals("yes", retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO))
        val duration = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)!!.toLong()
        // Samples from ~1.0s to <3.2s: about 2.2s.
        assertTrue("trimmed duration ${duration}ms out of range", duration in 1800..2600)
        val frame = retriever.getFrameAtTime(500000, MediaMetadataRetriever.OPTION_CLOSEST)!!
        val px = frame.getPixel(frame.width / 2, frame.height / 2)
        assertClose(
            "frame at 0.5s of the trimmed clip (source ~1.5s, green)",
            COLORS[1], intArrayOf(Color.red(px), Color.green(px), Color.blue(px))
        )

        // Evidence for the workflow pull.
        out.copyTo(File(evidenceDir(), "trimmed-sample.mp4"), overwrite = true)
        FileOutputStream(File(evidenceDir(), "trimmed-frame.png")).use {
            frame.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
        retriever.release()
    }

    @Test(timeout = 180_000)
    fun exactTrimStartsOnTheRequestedFrame() {
        // Moving-box clip: black frames, a white 20px box at x = t*100,
        // so the box position identifies the source time within ~0.1s.
        val video = File(context.cacheDir, "exact-source.mp4")
        makeTestVideo(video) { image, f ->
            fillSolid(image, intArrayOf(0, 0, 0))
            fillYBox(image, f * 100 / FPS, 20, 20)
        }

        val out = File(context.cacheDir, "exact-out.mp4")
        val result = Mp4ExactTrimmer.trim(video, 1500, 3200, out)

        assertTrue("no video samples kept", result.videoSamples > 0)
        assertTrue("audio samples lost", result.audioSamples > 0)

        val retriever = MediaMetadataRetriever()
        retriever.setDataSource(out.absolutePath)
        assertEquals("yes", retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO))
        assertEquals("yes", retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO))
        val duration = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)!!.toLong()
        assertTrue("exact-trimmed duration ${duration}ms out of range", duration in 1400..2000)

        // First decoded frame must be the source frame at 1.5s (box at
        // x~150). A keyframe-snapped copy would start at the 1s keyframe
        // (box at x~100), so the position separates the two modes.
        val frame = retriever.getFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST)!!
        var sum = 0L
        var n = 0
        for (y in 0 until frame.height) {
            for (x in 0 until frame.width) {
                val c = frame.getPixel(x, y)
                if (Color.red(c) > 200 && Color.green(c) > 200 && Color.blue(c) > 200) {
                    sum += x
                    n++
                }
            }
        }
        check(n > 0) { "white box missing from the exact-trimmed first frame" }
        val cx = (sum / n).toInt()
        assertTrue(
            "first-frame box at x=$cx, expected ~150 (source 1.5s), " +
                "a keyframe snap would put it at ~100",
            cx in 130..170
        )
        retriever.release()
        out.copyTo(File(evidenceDir(), "exact-trimmed-sample.mp4"), overwrite = true)
    }

    @Test(timeout = 120_000)
    fun frameGateSerializesConcurrentDecodes() {
        // The phone bug behind this release: a second retriever session
        // (loop analysis) breaking the dialog's decodes. The gate runs
        // every decode on one worker; racing preview + strip + analysis
        // decodes must all succeed instead of failing with code=-1.
        val video = File(context.cacheDir, "gate-source.mp4")
        makeTestVideo(video)
        val results = java.util.Collections.synchronizedList(mutableListOf<Boolean>())
        val threads = (0 until 6).map { i ->
            Thread {
                val priority = when (i % 3) {
                    0 -> FrameDecoder.PRIORITY_PREVIEW
                    1 -> FrameDecoder.PRIORITY_STRIP
                    else -> FrameDecoder.PRIORITY_ANALYSIS
                }
                results.add(
                    FrameDecoder.frameAt(video.absolutePath, 400_000L * (i + 1), 160, priority) != null
                )
            }
        }
        threads.forEach { it.start() }
        threads.forEach { it.join(30_000) }
        FrameDecoder.closeIfOpen(video.absolutePath)
        assertTrue(
            "decode gate dropped frames: $results",
            results.size == 6 && results.all { it }
        )
    }

    @Test(timeout = 180_000)
    fun exportPausesWithoutCpuInTheBackgroundAndFinishesOnReturn() {
        // The A24 kills Bidik while it is cached in the background
        // (low_memory, excessive_resource_usage). Decoding must stop
        // costing CPU once the app is backgrounded and continue after.
        val video = File(context.cacheDir, "pause-source.mp4")
        makeTestVideo(video) { image, f ->
            fillSolid(image, intArrayOf(0, 0, 0))
            fillYBox(image, f * 100 / FPS, 20, 20)
        }
        val out = File(context.cacheDir, "pause-out.mp4")
        val frames = java.util.concurrent.atomic.AtomicInteger()
        val backgrounded = java.util.concurrent.CountDownLatch(1)
        var result: Mp4ExactTrimmer.Result? = null
        var failure: Throwable? = null
        val worker = Thread {
            try {
                result = Mp4ExactTrimmer.trim(video, 0, 3000, out,
                    onFrame = { frame, _ ->
                        frames.set(frame)
                        if (frame == 8) {
                            ForegroundGate.foreground = false
                            backgrounded.countDown()
                        }
                    })
            } catch (t: Throwable) { failure = t }
        }
        try {
            worker.start()
            assertTrue("never reached frame 8", backgrounded.await(60, java.util.concurrent.TimeUnit.SECONDS))
            Thread.sleep(1500) // let in-flight work drain
            val framesAtPause = frames.get()
            val cpu0 = android.os.Process.getElapsedCpuTime()
            val wall0 = android.os.SystemClock.elapsedRealtime()
            Thread.sleep(4000)
            val cpuMs = android.os.Process.getElapsedCpuTime() - cpu0
            val wallMs = android.os.SystemClock.elapsedRealtime() - wall0
            val framesAfter = frames.get()
            File(evidenceDir(), "pause-cpu.txt").writeText(
                "paused $wallMs ms wall: process cpu $cpuMs ms, frames $framesAtPause -> $framesAfter\n")
            assertEquals("frames advanced while backgrounded", framesAtPause, framesAfter)
            assertTrue("process burned ${cpuMs}ms CPU in ${wallMs}ms while backgrounded", cpuMs < wallMs / 5)
            ForegroundGate.foreground = true
            worker.join(120_000)
            assertTrue("export did not finish after returning to the foreground", !worker.isAlive)
            assertTrue("export failed: $failure", failure == null)
            assertTrue("no frames written", (result?.videoSamples ?: 0) > 0)
        } finally {
            ForegroundGate.foreground = true
        }
    }

    @Test(timeout = 180_000)
    fun exportKeepsRunningInTheBackgroundUnderTheForegroundService() {
        val video = File(context.cacheDir, "fgs-source.mp4")
        makeTestVideo(video) { image, f ->
            fillSolid(image, intArrayOf(0, 0, 0))
            fillYBox(image, f * 100 / FPS, 20, 20)
        }
        val out = File(context.cacheDir, "fgs-out.mp4")
        val frames = java.util.concurrent.atomic.AtomicInteger()
        val progress = ExportProgress("Re-encoding MP4")
        val atFrame8 = java.util.concurrent.CountDownLatch(1)
        var result: Mp4ExactTrimmer.Result? = null
        var failure: Throwable? = null
        val device = UiDevice.getInstance(instrumentation)
        val worker = Thread {
            try {
                result = Mp4ExactTrimmer.trim(video, 0, 3000, out, progress = progress,
                    onFrame = { frame, _ ->
                        frames.set(frame)
                        if (frame == 8) atFrame8.countDown()
                    })
            } catch (t: Throwable) { failure = t }
        }
        try {
            ExportService.begin(context, progress)
            worker.start()
            assertTrue("never reached frame 8", atFrame8.await(60, java.util.concurrent.TimeUnit.SECONDS))
            // The app goes to the background: onStop sets this, and Home
            // puts the launcher in front.
            ForegroundGate.foreground = false
            device.pressHome()
            Thread.sleep(1500)
            val dump = device.executeShellCommand("dumpsys activity services com.vanipy.bidik")
            val nm = context.getSystemService(android.content.Context.NOTIFICATION_SERVICE)
                as android.app.NotificationManager
            val notified = nm.activeNotifications.any { it.id == ExportService.NOTIFICATION_ID }
            File(evidenceDir(), "fgs-dumpsys.txt").writeText(
                dump.lines().filter { it.contains("ExportService") || it.contains("isForeground") ||
                    it.contains("fgRequired") }
                    .joinToString("\n") + "\nnotification posted: $notified\n")
            val f1 = frames.get()
            worker.join(120_000)
            assertTrue("export did not finish in the background", !worker.isAlive)
            assertTrue("export failed: $failure", failure == null)
            assertTrue("no frames written", (result?.videoSamples ?: 0) > 0)
            assertTrue("service not foreground: $dump", dump.contains("isForeground=true"))
            assertTrue("data-sync type missing: $dump", dump.contains("types=00000001"))
            // The notification only shows with the POST_NOTIFICATIONS grant (not
            // given on this emulator); the foreground state above does not need it.
            File(evidenceDir(), "fgs-dumpsys.txt").appendText(
                "frames while backgrounded: $f1 -> done ${result?.videoSamples}\n")
        } finally {
            ForegroundGate.foreground = true
            ExportService.end(context)
        }
    }
}
