package com.vanipy.bidik

import android.app.Activity
import android.app.ActivityManager
import android.app.Instrumentation
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.os.Build
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import java.util.regex.Pattern
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.BeforeClass
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Runtime check of the screen recorder on a real (emulator) system: the
 * system consent dialog is answered through UiAutomator, a few seconds
 * of the actual screen are recorded, the recording is stopped from the
 * app's own stop control, and the saved MP4 is probed for codec, size,
 * duration and non-uniform frame content. Evidence (MP4s plus frames) is
 * copied to the app-data dir the CI workflow pulls.
 *
 * Two recording shapes are covered:
 *  - animated: the UI keeps changing while recording (the app's status
 *    line is ticked), the shape of the widget-animation use case;
 *  - static: the screen is untouched for the whole window. Run
 *    44371384389 showed a direct MediaRecorder feed compresses still
 *    time (1.7s from a 6s window); the encoder must preserve elapsed
 *    time through stillness, including the still tail at stop.
 *
 * The system dialog labels differ across API levels, so the accept and
 * dismiss steps try the known variants and fail with a window dump when
 * none appears.
 */
@RunWith(AndroidJUnit4::class)
class ScreenRecordTest {

    private val instrumentation: Instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context: Context = instrumentation.targetContext
    private lateinit var device: UiDevice
    private var scenario: ActivityScenario<MainActivity>? = null

    /**
     * The recording options live in their own activity (ScreenRecordActivity),
     * so a target painted into MainActivity's content is behind the window the
     * recorder actually captures. Run 50647273146 recorded 7.5s of the options
     * page with the test's marker absent and every sampled frame identical: the
     * loop search correctly found no motion, and the test blamed the search.
     */
    private var recScenario: ActivityScenario<ScreenRecordActivity>? = null

    companion object {
        /**
         * Evidence is cleared once per run, not per test: clearing in
         * setUp let a later test wipe the files an earlier test had
         * already copied (run 44375141949 pulled zero evidence files).
         */
        @JvmStatic
        @BeforeClass
        fun clearEvidenceOnce() {
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            context.getExternalFilesDir("recordings-evidence")?.listFiles()
                ?.forEach { it.delete() }
        }
    }

    @Before
    fun setUp() {
        device = UiDevice.getInstance(instrumentation)
        // A freshly booted emulator sits on the lock screen; the app's
        // windows are not reachable through UiAutomator until it is gone.
        device.wakeUp()
        device.executeShellCommand("wm dismiss-keyguard")
        device.waitForIdle(5_000)
        RecordingStore.dir(context).listFiles()?.forEach { it.delete() }
        RecordingStore.clearActive(context)
        // Each test opts into the recording options it exercises; the
        // baseline tests keep the original immediate, manual-stop,
        // full-screen behavior.
        RecordOptions.setDelaySeconds(context, 0)
        RecordOptions.setAutoStopSeconds(context, 0)
        RecordOptions.setBarsHidden(context, false)
        RecordOptions.setSoundEnabled(context, false)
        RecordOptions.setMicEnabled(context, false)
        RecordOptions.setMotionEnabled(context, false)
        RecordOptions.setDotEnabled(context, false)
        RecordOptions.setShakeEnabled(context, false)
    }

    @After
    fun tearDown() {
        // Never leave a recording session or an activity behind a test.
        if (RecordingStore.activeName(context) != null) {
            context.startService(
                Intent(context, ScreenRecordService::class.java)
                    .setAction(ScreenRecordService.ACTION_STOP)
            )
            // Kept after the wait below turned out to be a no-op: a recording
            // that was still running when the test ended must not still be
            // writing while the next test's setUp deletes its files.
            Thread.sleep(2_000)
        }
        awaitServiceStopped()
        scenario?.close()
        scenario = null
        recScenario?.close()
        recScenario = null
    }

    /**
     * Waits until the recorder service itself has stopped, not until it has
     * cleared the active recording.
     *
     * The service clears the active name before it decides whether the take
     * saved, moves the file, broadcasts the outcome and stops itself. Coverage
     * of that finish path is written when the instrumentation session ends, so a
     * test that returns while the service is still finishing loses those lines:
     * ScreenRecordService lines 430 to 441 and ScreenRecordActivity's failed
     * status went missing in one run and were present in the next, on identical
     * code. Waiting on the service, not on the recording name, is the difference
     * between a test that proves the finish path ran and one that races it.
     *
     * Known limitation, measured: on API 34 getRunningServices can answer with an
     * empty list even for this app's own service, so this wait usually returns on
     * its first check. It is a best-effort guard, not the thing that makes the
     * measurement deterministic - the cancel test below is.
     */
    private fun awaitServiceStopped(timeoutMs: Long = 20_000) {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            val running = am.getRunningServices(Int.MAX_VALUE).any {
                it.service.className == ScreenRecordService::class.java.name
            }
            if (!running) return
            Thread.sleep(100)
        }
    }

    /**
     * A screenshot taken by the test itself, into the app's own evidence dir.
     * The failure that made this necessary: the class failed at the consent step
     * and a screencap from outside the test only showed the launcher after the
     * instrumentation had torn everything down. What the test sees has to come
     * from inside the test.
     */
    private fun diagnosisShot(name: String) {
        try {
            val dir = File(context.getExternalFilesDir("recordings-evidence"), "diagnosis")
            dir.mkdirs()
            device.takeScreenshot(File(dir, name))
        } catch (_: Exception) {
            // a missing screenshot must never be what fails a test
        }
    }

    @Test
    fun consentDeniedRecordsNothing() {
        launchMain()
        diagnosisShot("consent-0-main.png")
        clickAppButton("Screen recording")
        startCapture()
        diagnosisShot("consent-1-after-start.png")
        // Dismiss the system consent prompt; labels vary by API level.
        val dismissed = clickFirstSystemOption(30_000, "Don't allow", "Cancel", "CANCEL", "Deny")
        diagnosisShot("consent-2-after-dismiss.png")
        assertTrue("consent dialog never appeared or had no deny button: " + windowDump(), dismissed)
        Thread.sleep(2_000)
        assertTrue("denied consent must not create a recording", RecordingStore.list(context).isEmpty())
        assertNull(RecordingStore.activeName(context))
    }

    /**
     * A second start while a recording is already running.
     *
     * This is the state a stale notification or a second tap reaches, and the one place a JVM test
     * cannot go: the companion's active flag has a private setter, so the only way into it is a real
     * session. What the service does with the second start is end the take it already has rather
     * than run a second one beside it, and that is what this asserts - the clip saves, the session
     * is gone, and no second take appears.
     */
    @Test
    fun aSecondStartWhileRecordingEndsTheTakeItAlreadyHas() {
        val before = recordingsPresent()
        startConsentedRecording()
        waitForStopControl()
        assertNotNull("no session was running to start twice", RecordingStore.activeName(context))

        context.startService(
            Intent(context, ScreenRecordService::class.java)
                .setAction(ScreenRecordService.ACTION_START)
                .putExtra(ScreenRecordService.EXTRA_RESULT_CODE, Activity.RESULT_OK)
        )
        val recording = waitForRecording(30_000, before)

        assertNotNull("the second start left no saved clip behind: " + windowDump(), recording)
        assertNull("a second start left a session active", RecordingStore.activeName(context))
        assertEquals(
            "the second start began a take of its own",
            before.size + 1,
            recordingsPresent().size
        )
    }

    /**
     * The motion sidecar's own failure path: the CSV partial is taken away while the session runs,
     * so nothing can be saved beside the clip.
     *
     * The clip is the thing the user asked for and the sidecar is an extra, so losing the sidecar
     * must cost the clip nothing. This is also the only way into the branch that deletes a sidecar
     * partial nobody can save: the file has to vanish from under the writer, which no JVM test can
     * do because there is no session to take it from.
     */
    @Test
    fun aMotionSidecarWhosePartialVanishesDoesNotCostTheClip() {
        RecordOptions.setMotionEnabled(context, true)
        val before = recordingsPresent()
        startConsentedRecording()
        val stop = waitForStopControl()

        val partial = waitForMotionPartial(20_000)
        assertNotNull("the motion sidecar never started: " + windowDump(), partial)
        assertTrue("the motion partial could not be removed", partial!!.delete())
        Thread.sleep(1_000)
        stop.click()

        val recording = waitForRecording(30_000, before)
        assertNotNull("a lost motion sidecar cost the clip: " + windowDump(), recording)
        val sidecar = File(
            RecordingStore.dir(context),
            recording!!.nameWithoutExtension + ".motion.csv"
        )
        assertFalse("a sidecar was saved after its partial was deleted", sidecar.exists())
    }

    private fun waitForMotionPartial(timeoutMs: Long): File? {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            val found = context.cacheDir.listFiles()?.firstOrNull {
                it.name.endsWith(".motion.csv.part")
            }
            if (found != null) return found
            Thread.sleep(250)
        }
        return null
    }

    /**
     * A consent that came back OK with no projection token in it.
     *
     * This is the crafted input that makes getMediaProjection itself throw, which is the only way
     * into the service's catch around it: every honest path through the consent dialog hands back a
     * token the system issued. Nothing may be left running and nothing may be written - a screen
     * recorder that reports success and captures nothing is the worst answer available.
     *
     * Two things this may discover rather than prove, and both are worth knowing: whether the
     * platform refuses the token at getMediaProjection or later at createVirtualDisplay, and whether
     * Android 14 lets the mediaProjection foreground type start before a projection exists. If the
     * second one refuses, the service crashes rather than reporting failed, and that is a product
     * bug this test found rather than a test to weaken.
     */
    @Test
    fun aStartWithConsentButNoProjectionReportsFailedInsteadOfRecording() {
        launchMain()
        clickAppButton("Screen recording")
        val before = recordingsPresent()

        val states = java.util.Collections.synchronizedList(ArrayList<String>())
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(receiverContext: Context?, intent: Intent?) {
                intent?.getStringExtra(ScreenRecordService.EXTRA_STATE)?.let { states.add(it) }
            }
        }
        androidx.core.content.ContextCompat.registerReceiver(
            context,
            receiver,
            IntentFilter(ScreenRecordService.ACTION_STATUS),
            androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED
        )
        try {
            context.startService(
                Intent(context, ScreenRecordService::class.java)
                    .setAction(ScreenRecordService.ACTION_START)
                    .putExtra(ScreenRecordService.EXTRA_RESULT_CODE, Activity.RESULT_OK)
                    .putExtra(ScreenRecordService.EXTRA_RESULT_DATA, Intent("com.vanipy.bidik.NO_TOKEN"))
            )
            val deadline = System.currentTimeMillis() + 20_000
            while (System.currentTimeMillis() < deadline && states.isEmpty()) Thread.sleep(250)
        } finally {
            context.unregisterReceiver(receiver)
        }
        awaitServiceStopped()

        assertTrue(
            "the service never told the user what happened: " + states + " " + windowDump(),
            states.contains(ScreenRecordService.STATE_FAILED)
        )
        assertNull("a consent with no token left a session active", RecordingStore.activeName(context))
        assertEquals(
            "a consent with no token wrote a recording",
            before,
            recordingsPresent()
        )
    }

    /**
     * The microphone alone, with app sound off.
     *
     * The two sound options build the same recorder differently: with app sound on it is handed the
     * projection, with the microphone alone it is handed nothing. Only this shape reaches that second
     * argument, and a take that is microphone-only is a real thing users ask for - a voice memo over
     * a silent screen.
     */
    @Test
    fun aMicOnlyTakeCarriesItsSound() {
        RecordOptions.setSoundEnabled(context, false)
        RecordOptions.setMicEnabled(context, true)
        val before = recordingsPresent()
        startConsentedRecording()
        val stop = waitForStopControl()
        Thread.sleep(3_000)
        stop.click()

        val recording = waitForRecording(30_000, before)
        assertNotNull("no saved recording: " + windowDump(), recording)
        val retriever = MediaMetadataRetriever()
        retriever.setDataSource(recording!!.absolutePath)
        val hasAudio = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO)
        retriever.release()
        assertEquals("a microphone-only take has no audio track", "yes", hasAudio)
    }

    /**
     * The live dot on its own, with the motion sidecar off.
     *
     * The three motion toggles are independent: the dot reads the same sensor stream as the sidecar
     * but writes no file, so a dot-only take reaches cleanup with a motion log and no partial to move.
     * That is the shape where the sidecar's save is skipped for want of a file rather than for want of
     * a recording, and nothing had recorded it.
     */
    @Test
    fun aDotOnlyTakeSavesTheClipAndWritesNoSidecar() {
        RecordOptions.setDotEnabled(context, true)
        val before = recordingsPresent()
        startConsentedRecording()
        val stop = waitForStopControl()
        Thread.sleep(2_000)
        stop.click()

        val recording = waitForRecording(30_000, before)
        assertNotNull("a dot-only take saved nothing: " + windowDump(), recording)
        val sidecar = File(
            RecordingStore.dir(context),
            recording!!.nameWithoutExtension + ".motion.csv"
        )
        assertFalse("a dot-only take wrote a motion sidecar", sidecar.exists())
    }

    /**
     * The same cancel as the countdown test above, with the motion log running.
     *
     * A cancel is the only cleanup where a take is torn down with the motion log live and nothing saved,
     * so it is the only way to the side of the sidecar's save where the take is not usable. Without it
     * that side reads as unreachable when it is merely untested - and a user does cancel during the
     * countdown with the shake or dot option on.
     */
    @Test
    fun aCancelDuringTheCountdownWithMotionOnKeepsNoSidecar() {
        RecordOptions.setMotionEnabled(context, true)
        RecordOptions.setDelaySeconds(context, 5)
        val states = recordStatusStates()
        val before = recordingsPresent()
        startConsentedRecording()

        assertTrue(
            "expected the countdown state, got $states",
            waitForState(states, ScreenRecordService.STATE_STARTING, 10_000)
        )
        context.startService(
            Intent(context, ScreenRecordService::class.java)
                .setAction(ScreenRecordService.ACTION_STOP)
        )
        assertTrue(
            "a stop during the countdown must cancel the take, saw $states",
            waitForState(states, ScreenRecordService.STATE_CANCELED, 15_000)
        )
        assertEquals("a canceled take must leave no recording behind", before, recordingsPresent())
        assertTrue(
            "a canceled take left a motion sidecar behind",
            RecordingStore.dir(context).listFiles()?.none { it.name.endsWith(".motion.csv") } ?: true
        )
    }

    @Test
    fun animatedRecordingPreservesElapsedTime() {
        val before = recordingsPresent()
        startConsentedRecording()
        val stop = waitForStopControl()

        // Record ~6s while the UI keeps changing (the widget-animation
        // use case): deterministic status ticks guarantee compositor
        // frames through the whole window.
        val recordDeadline = System.currentTimeMillis() + 6_000
        var tick = 0
        while (System.currentTimeMillis() < recordDeadline) {
            tick++
            scenario!!.onActivity { it.status.text = "recording tick $tick" }
            Thread.sleep(200)
        }
        stop.click()

        val recording = waitForRecording(30_000, before)
        assertNotNull("no saved recording after stop: " + windowDump(), recording)
        assertPlayableVideo(recording!!, frameUs = 1_500_000, what = "animated")
        // Elapsed time must survive: 6s of motion, generous upper bound.
        assertElapsed(recording, minimumMs = 5_400, maximumMs = 20_000, what = "animated")

        copyEvidence(recording, "mid-frame.png", frameUs = 1_500_000)
    }

    @Test
    fun staticRecordingPreservesElapsedTime() {
        val before = recordingsPresent()
        startConsentedRecording()
        val stop = waitForStopControl()

        // No UI changes at all: the compositor is idle for the whole
        // window and through the stop. The recorder must still produce a
        // video whose duration is the real elapsed time (regression case
        // for the 1.7s-from-6s direct-feed failure).
        Thread.sleep(6_000)
        stop.click()

        val recording = waitForRecording(30_000, before)
        assertNotNull("no saved recording after stop: " + windowDump(), recording)
        assertPlayableVideo(recording!!, frameUs = 1_000_000, what = "static")
        assertElapsed(recording, minimumMs = 5_400, maximumMs = 20_000, what = "static")
        // The still tail must be in the file: a frame late in the video
        // decodes and shows the screen.
        assertPlayableVideo(recording, frameUs = 5_000_000, what = "static tail")

        copyEvidence(recording, "static-tail-frame.png", frameUs = 5_000_000)
    }

    /**
     * A 4s start delay must leave those 4s out of the clip: the
     * broadcast state stays "starting" during the countdown, and the
     * saved video's duration tracks only the time after it.
     */
    /**
     * A stop during the start-delay countdown cancels the take.
     *
     * This is the branch that made the device coverage swing: the finish path
     * deletes the partial file and broadcasts STATE_CANCELED, and nothing in the
     * suite reached it on purpose. Whether it was measured came down to whether
     * some take happened to end without a usable file, which is why
     * ScreenRecordService lines 430 to 441 were covered in one run and missed in
     * the next on identical code. A canceled take is a state the app really has,
     * so it gets its own test instead of being left to luck.
     */
    @Test
    fun aStopDuringTheCountdownCancelsInsteadOfSavingAnEmptyClip() {
        RecordOptions.setDelaySeconds(context, 5)
        val states = recordStatusStates()
        val before = recordingsPresent()
        launchMain()
        clickAppButton("Screen recording")
        startCapture()
        clickFirstSystemOption(10_000, "Entire screen")
        val accepted = clickFirstSystemOption(30_000, "Share screen", "Start now", "START NOW")
        assertTrue("consent dialog never appeared: " + windowDump(), accepted)

        assertTrue("expected the countdown state, got $states",
            waitForState(states, ScreenRecordService.STATE_STARTING, 10_000))
        context.startService(
            Intent(context, ScreenRecordService::class.java)
                .setAction(ScreenRecordService.ACTION_STOP)
        )
        assertTrue("a stop during the countdown must cancel the take, saw $states",
            waitForState(states, ScreenRecordService.STATE_CANCELED, 15_000))
        assertEquals("a canceled take must leave no recording behind",
            before, recordingsPresent())
    }

    /**
     * A take whose partial file disappears ends as failed, not saved.
     *
     * The sibling of the cancel test: same branch of the finish path, the other
     * arm. ScreenRecordService deletes the partial and broadcasts STATE_FAILED
     * when there is nothing left to move into place. Deleting the .part file
     * while the recorder is writing is a real thing that happens - storage
     * cleared under a running take - and it is deterministic, unlike waiting for
     * a take to come out empty by itself.
     */
    @Test
    fun aTakeWhosePartialVanishesReportsFailedInsteadOfSaved() {
        val states = recordStatusStates()
        val before = recordingsPresent()
        launchMain()
        clickAppButton("Screen recording")
        startCapture()
        clickFirstSystemOption(10_000, "Entire screen")
        val accepted = clickFirstSystemOption(30_000, "Share screen", "Start now", "START NOW")
        assertTrue("consent dialog never appeared: " + windowDump(), accepted)
        assertTrue("recording never started: $states",
            waitForState(states, ScreenRecordService.STATE_RECORDING, 15_000))

        Thread.sleep(1_000)
        val partials = context.cacheDir.listFiles { f -> f.name.endsWith(".part") } ?: emptyArray()
        assertTrue("expected a partial file to be written, found none in " +
            context.cacheDir.absolutePath, partials.isNotEmpty())
        partials.forEach { it.delete() }

        waitForStopControl().click()
        assertTrue("a take whose partial vanished must report failure, saw $states",
            waitForState(states, ScreenRecordService.STATE_FAILED, 20_000))
        assertEquals("a failed take must leave no recording behind",
            before, recordingsPresent())
    }

    @Test
    fun delayedStartTrimsClipStart() {
        RecordOptions.setDelaySeconds(context, 5)
        val states = recordStatusStates()
        launchMain()
        val before = recordingsPresent()
        clickAppButton("Screen recording")
        // Same missing press as the rest of the class: the consent intent is
        // created by RECORD SCREEN, not by the navigation to the options page.
        startCapture()
        clickFirstSystemOption(10_000, "Entire screen")
        val accepted = clickFirstSystemOption(30_000, "Share screen", "Start now", "START NOW")
        assertTrue("consent dialog never appeared: " + windowDump(), accepted)

        Thread.sleep(1_500)
        synchronized(states) {
            assertTrue("expected the countdown state 1.5s after consent, got $states",
                states.isNotEmpty() && states.last() == ScreenRecordService.STATE_STARTING)
        }
        assertTrue("recording must begin after the 5s delay: $states",
            waitForState(states, ScreenRecordService.STATE_RECORDING, 10_000))

        // Record ~3s past the delay, then stop from the app.
        Thread.sleep(3_000)
        waitForStopControl().click()

        val recording = waitForRecording(30_000, before)
        assertNotNull("no saved recording after delayed start", recording)
        // Wall time consent-to-stop was ~8s; only the ~3s after the
        // countdown belong in the file.
        assertElapsed(recording!!, minimumMs = 2_200, maximumMs = 6_000, what = "delayed")
        assertTrue("status sequence must run starting->recording->saved: $states",
            waitForState(states, ScreenRecordService.STATE_SAVED, 10_000))
        copyEvidence(recording, "delayed-frame.png", frameUs = 1_500_000)
    }

    /**
     * With an auto-stop duration the recording saves itself: no stop
     * tap, no return to the app, so the tail of the clip shows the
     * target screen rather than the trip back.
     */
    @Test
    fun autoStopSavesWithoutInteraction() {
        RecordOptions.setDelaySeconds(context, 0)
        RecordOptions.setAutoStopSeconds(context, 15)
        launchMain()
        val before = recordingsPresent()
        clickAppButton("Screen recording")
        // Same missing press as the rest of the class: the consent intent is
        // created by RECORD SCREEN, not by the navigation to the options page.
        startCapture()
        clickFirstSystemOption(10_000, "Entire screen")
        val accepted = clickFirstSystemOption(30_000, "Share screen", "Start now", "START NOW")
        assertTrue("consent dialog never appeared: " + windowDump(), accepted)

        // No further interaction: the session must end and save alone.
        val recording = waitForRecording(45_000, before)
        assertNotNull("auto-stop never saved the recording", recording)
        assertPlayableVideo(recording!!, frameUs = 1_000_000, what = "auto-stop")
        assertElapsed(recording, minimumMs = 13_000, maximumMs = 25_000, what = "auto-stop")
        copyEvidence(recording, "autostop-frame.png", frameUs = 2_000_000)
    }

    /**
     * The hidden-bars option crops the status and navigation bars in the
     * encoder: the saved video is shorter by exactly the two bands, and
     * its pixels match the middle band of a full-screen recording.
     */
    @Test
    fun hiddenBarsCropTheVideo() {
        val bands = SystemBars.bands(context)
        assertTrue("emulator must report a status bar", bands.topPx > 0)

        // Reference: full-screen recording of the untouched UI.
        val before = recordingsPresent()
        startConsentedRecording()
        waitForStopControl()
        Thread.sleep(4_000)
        waitForStopControl().click()
        val full = waitForRecording(30_000, before)
        assertNotNull(full)
        val fullDims = videoDims(full!!)
        val fullFrame = frameAt(full, 1_500_000)
        assertNotNull(fullFrame)

        RecordingStore.dir(context).listFiles()?.forEach { it.delete() }
        RecordOptions.setBarsHidden(context, true)
        scenario?.close()
        val before2 = recordingsPresent()
        startConsentedRecording()
        waitForStopControl()
        Thread.sleep(4_000)
        waitForStopControl().click()
        val cropped = waitForRecording(30_000, before2)
        assertNotNull(cropped)
        val croppedDims = videoDims(cropped!!)

        assertEquals(fullDims.first, croppedDims.first)
        assertEquals(
            "cropped height must drop exactly the two bar bands",
            fullDims.second - bands.topPx - bands.bottomPx, croppedDims.second
        )

        // Pixel proof: the cropped frame is the middle band of the full
        // frame, not the top of it (which holds the status bar).
        val croppedFrame = frameAt(cropped, 1_500_000)
        assertNotNull(croppedFrame)
        val mad = bandDifference(fullFrame!!, bands.topPx, croppedFrame!!)
        assertTrue("cropped frame differs from the matching full-frame band (mad=$mad)", mad < 25.0)

        copyEvidence(cropped, "cropped-bars-frame.png", frameUs = 1_500_000)
    }

    /**
     * End to end for the GIF path: record a structured, cyclical
     * target - a bright marker stepping through four corner positions
     * over a static dark-slate background, 400ms per phase, a 1.6s
     * cycle - let the loop search find the cycle, export its span, and
     * verify the GIF's marker, frame count, size and decodability.
     *
     * The target is deliberately not a flat full-screen blink: a
     * mostly-black frame pair could be endpoint-identical without any
     * meaningful recurrence, so the marker and background give every
     * sampled frame real structure. Seam evidence therefore covers the
     * frames NEIGHBORING the endpoints too: identical endpoints alone
     * could hide a jump at the wrap, and matching the frames one phase
     * after both endpoints shows the wrap continues the same motion
     * step as the loop interior.
     */
    @Test
    fun loopFoundAndGifExported() {
        val bg = 0xFF334455.toInt()
        val markerColor = 0xFFFFFF00.toInt()
        val sizePx = 120
        val phaseMs = 400L
        val laidOut = java.util.concurrent.CountDownLatch(1)
        lateinit var marker: android.widget.ImageView
        var baseX = 0f
        var baseY = 0f
        var stepX = 0f
        var stepY = 0f
        // Phase 0 goes up BEFORE consent so every sampled frame is part
        // of the cycle.
        recScenario = ActivityScenario.launch(ScreenRecordActivity::class.java)
        recScenario!!.onActivity {
            it.window.decorView.setBackgroundColor(bg)
            marker = android.widget.ImageView(it)
            marker.setBackgroundColor(markerColor)
            // The decor view, not android.R.id.content: this is the window the
            // recorder captures, and a marker inside the activity's own content
            // gets swapped out when the options page re-renders.
            val root = it.window.decorView as android.widget.FrameLayout
            root.addView(marker, android.widget.FrameLayout.LayoutParams(sizePx, sizePx))
            marker.post {
                stepX = root.width / 4f
                stepY = root.height / 6f
                baseX = (root.width - sizePx) / 2f
                baseY = (root.height - sizePx) / 2f
                marker.x = baseX - stepX
                marker.y = baseY - stepY
                laidOut.countDown()
            }
        }
        assertTrue("marker view never laid out", laidOut.await(5, java.util.concurrent.TimeUnit.SECONDS))
        val before = recordingsPresent()
        startCapture()
        clickFirstSystemOption(10_000, "Entire screen")
        val accepted = clickFirstSystemOption(30_000, "Share screen", "Start now", "START NOW")
        assertTrue("consent dialog never appeared: " + windowDump(), accepted)
        waitForStopControl()

        val deadline = System.currentTimeMillis() + 6_800
        var phase = 0
        while (System.currentTimeMillis() < deadline) {
            phase = (phase + 1) % 4
            val p = phase
            recScenario!!.onActivity {
                marker.x = baseX + (if (p == 1 || p == 2) stepX else -stepX)
                marker.y = baseY + (if (p >= 2) stepY else -stepY)
            }
            Thread.sleep(phaseMs)
        }
        waitForStopControl().click()
        val recording = waitForRecording(30_000, before)
        assertNotNull(recording)

        val result = LoopSampler.analyzeClip(recording!!).result
        // Evidence first: whatever the assertions decide, the analyzed
        // clip and the search's own numbers land in the artifact.
        recording.copyTo(java.io.File(evidenceDir(), "loop-source-" + recording.name), overwrite = true)
        if (result.candidates.isNotEmpty()) {
            // The matcher's own view of the top candidate's endpoints:
            // the 64x36 luma grids it compared, saved as PNGs. When the
            // full-resolution seam frames disagree with the grid seam,
            // these show which side misread the screen.
            val probe = MediaMetadataRetriever()
            probe.setDataSource(recording.absolutePath)
            val topForProbe = result.candidates.first()
            for (pair in listOf("start" to topForProbe.startMs, "end" to topForProbe.endMs)) {
                val g = LoopSampler.sampleGrid(probe, pair.second * 1000L)
                if (g != null) {
                    val px = IntArray(LoopAnalyzer.GRID_W * LoopAnalyzer.GRID_H) { i ->
                        val v = g[i].toInt() and 0xFF
                        (0xFF shl 24) or (v shl 16) or (v shl 8) or v
                    }
                    val bmp = Bitmap.createBitmap(
                        px, LoopAnalyzer.GRID_W, LoopAnalyzer.GRID_H, Bitmap.Config.ARGB_8888
                    )
                    saveEvidenceBitmap("loop-grid-" + pair.first + ".png", bmp)
                }
            }
            probe.release()
        }
        java.io.File(evidenceDir(), "loop-analysis.txt").writeText(
            "duration recording=${recording.name} size=${recording.length()}\n" +
            "candidates:\n" +
            result.candidates.joinToString("\n") {
                "  span=${it.startMs}-${it.endMs} seam=${it.seam}"
            } + "\nbestEffort=${result.bestEffort}\n"
        )
        assertTrue("no loop candidate in a periodic recording", result.candidates.isNotEmpty())
        val top = result.candidates.first()
        assertTrue("seam ${top.seam} too low for the periodic screen", top.seam >= 0.95)
        val gif = java.io.File(context.cacheDir, "loop-test.gif")
        gif.delete()
        val outcome = GifExporter.export(recording, top.startMs, top.endMs, gif)
        assertTrue("GIF too small to be real: ${outcome.bytes}", outcome.bytes > 2_000)
        assertTrue("GIF wider than the cap", outcome.width <= GifExporter.DEFAULT_MAX_WIDTH)
        // Frame budget derives from the actual span at 10 fps: a doubled
        // span pick (the known loop tune gap) still yields a sane GIF.
        val spanMs = top.endMs - top.startMs
        val expectedFrames = (spanMs * GifExporter.DEFAULT_FPS / 1000).toInt()
        assertTrue(
            "frame count ${outcome.frames} far from span*fps ($expectedFrames)",
            outcome.frames in (expectedFrames / 2)..(expectedFrames * 3 / 2 + 1)
        )
        val bytes = gif.readBytes()
        assertEquals("GIF89a", String(bytes, 0, 6))
        assertTrue(
            "missing the infinite-loop marker",
            String(bytes, Charsets.ISO_8859_1).contains("NETSCAPE2.0")
        )
        val decoded = android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        assertNotNull("GIF does not decode on Android", decoded)
        assertEquals(outcome.width, decoded!!.width)
        assertEquals(outcome.height, decoded.height)
        gif.copyTo(java.io.File(evidenceDir(), gif.name), overwrite = true)

        // Accuracy check comes AFTER the export on purpose: the export
        // proof must survive a mis-tuned span pick (the span accuracy is
        // a known, loudly-reported tune gap, non-gating for the build).
        assertTrue(
            "loop span ${top.startMs}-${top.endMs} is not the ~1.6s cycle",
            top.endMs - top.startMs in 1_200..2_000
        )

        // Seam evidence at full resolution: the source frames at the
        // loop endpoints must be (nearly) the same picture, or the GIF
        // visibly jumps at the wrap. Saved as PNGs for eyeballing.
        val durationMs = run {
            val r = MediaMetadataRetriever()
            r.setDataSource(recording.absolutePath)
            val d = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)!!.toLong()
            r.release()
            d
        }
        // OPTION_CLOSEST, not the sync-frame default: the encoder
        // keyframes once a second, so CLOSEST_SYNC can return frames a
        // second away from the endpoints and fail a correct loop (run
        // 44671971209: MAD 19 on a verified exact loop, MAD 0.01 with
        // accurate extraction).
        val seamA = frameAt(
            recording, top.startMs * 1000L, MediaMetadataRetriever.OPTION_CLOSEST
        )
        val seamB = frameAt(
            recording, top.endMs * 1000L, MediaMetadataRetriever.OPTION_CLOSEST
        )
        assertNotNull("no frame at loop start", seamA)
        assertNotNull("no frame at loop end", seamB)
        saveEvidenceBitmap("loop-seam-start.png", seamA!!)
        saveEvidenceBitmap("loop-seam-end.png", seamB!!)
        val mad = meanAbsDiff(seamA!!, seamB!!)
        assertTrue("loop endpoints differ on screen (MAD $mad)", mad <= 12.0)

        // Neighbor evidence one phase (400ms) past the endpoints. If
        // the wrap jumped, only the endpoints would match; the frames
        // one phase on must continue the same motion step on both
        // sides. OPTION_CLOSEST reads the frame nearest the requested
        // time, not the nearest sync frame, so the phase offset is real.
        val nextA = if (top.endMs + phaseMs < durationMs)
            frameAt(recording, (top.startMs + phaseMs) * 1000L, MediaMetadataRetriever.OPTION_CLOSEST) else null
        val nextB = if (nextA != null)
            frameAt(recording, (top.endMs + phaseMs) * 1000L, MediaMetadataRetriever.OPTION_CLOSEST) else null
        if (nextA != null && nextB != null) {
            val madNext = meanAbsDiff(nextA, nextB)
            assertTrue(
                "frames one phase after the loop endpoints differ (MAD $madNext)",
                madNext <= 12.0
            )
            saveEvidenceBitmap("loop-seam-start-next.png", nextA)
            saveEvidenceBitmap("loop-seam-end-next.png", nextB)
        } else {
            assertTrue("loop starts at 0: no earlier neighbor frame", top.startMs >= phaseMs)
            val prevA = frameAt(recording, (top.startMs - phaseMs) * 1000L, MediaMetadataRetriever.OPTION_CLOSEST)
            val prevB = frameAt(recording, (top.endMs - phaseMs) * 1000L, MediaMetadataRetriever.OPTION_CLOSEST)
            assertNotNull(prevA)
            assertNotNull(prevB)
            val madPrev = meanAbsDiff(prevA!!, prevB!!)
            assertTrue(
                "frames one phase before the loop endpoints differ (MAD $madPrev)",
                madPrev <= 12.0
            )
            saveEvidenceBitmap("loop-seam-start-prev.png", prevA)
            saveEvidenceBitmap("loop-seam-end-prev.png", prevB)
        }

        // The target is structured, not a flat blink: the mid-loop
        // frame shows the marker in the opposite position (real motion
        // between phases), and the seam frame itself carries structure
        // beyond the bare background color.
        val mid = frameAt(
            recording,
            (top.startMs + (top.endMs - top.startMs) / 2) * 1000L,
            MediaMetadataRetriever.OPTION_CLOSEST
        )
        assertNotNull(mid)
        val motion = meanAbsDiff(seamA, mid!!)
        assertTrue("mid-loop frame shows no motion against the seam (MAD $motion)", motion > 8.0)
        saveEvidenceBitmap("loop-mid-frame.png", mid)
        val flat = android.graphics.Bitmap.createBitmap(seamA.width, seamA.height, seamA.config)
        flat.eraseColor(bg)
        val structure = meanAbsDiff(seamA, flat)
        assertTrue("seam frame is the flat background (MAD $structure)", structure > 5.0)
    }

    @Test
    fun noLoopInNonRepeatingRecording() {
        // A marker steps through six positions that never repeat, so the
        // screen really moves and never returns to an earlier state: a clean
        // loop must NOT be reported. bestEffort (below the bar) is allowed; a
        // confident candidate is not.
        //
        // The marker goes on ScreenRecordActivity's decor view, the window the
        // recorder captures. This test used to paint six greys into
        // MainActivity's content, which the options page covers - so the clip
        // was a static screen and "no loop" was true of a picture that never
        // moved. It passed without testing anything (found 20 Dec, run
        // 50648393837).
        // Black on the light options page, not yellow: a yellow patch on a
        // near-white page differs by about 14 luma, so two frames with the
        // marker in different places still score ~0.98 and the search is right
        // to call that a seamless loop - run 50649238561 reported seam 0.9298
        // on this motion. The test wants motion the eye can see, so the marker
        // has to be visible: 120px of black, ~200 luma away from the page.
        val markerColor = 0xFF000000.toInt()
        val sizePx = 120
        val phaseMs = 400L
        val laidOut = java.util.concurrent.CountDownLatch(1)
        lateinit var marker: android.widget.ImageView
        var spots: List<Pair<Float, Float>> = emptyList()
        recScenario = ActivityScenario.launch(ScreenRecordActivity::class.java)
        recScenario!!.onActivity {
            marker = android.widget.ImageView(it)
            marker.setBackgroundColor(markerColor)
            val root = it.window.decorView as android.widget.FrameLayout
            root.addView(marker, android.widget.FrameLayout.LayoutParams(sizePx, sizePx))
            marker.post {
                val w = root.width.toFloat()
                val h = root.height.toFloat()
                spots = listOf(
                    Pair(4f, 4f),
                    Pair(w - sizePx - 4f, 4f),
                    Pair(w - sizePx - 4f, h / 2f),
                    Pair(4f, h / 2f),
                    Pair(w / 2f - sizePx / 2f, h - sizePx - 160f),
                    Pair(w / 2f - sizePx / 2f, h / 3f)
                )
                marker.x = spots[0].first
                marker.y = spots[0].second
                laidOut.countDown()
            }
        }
        assertTrue("marker view never laid out", laidOut.await(5, java.util.concurrent.TimeUnit.SECONDS))

        val before = recordingsPresent()
        startCapture()
        clickFirstSystemOption(10_000, "Entire screen")
        val accepted = clickFirstSystemOption(30_000, "Share screen", "Start now", "START NOW")
        assertTrue("consent dialog never appeared: " + windowDump(), accepted)
        waitForStopControl()

        for (spot in spots) {
            recScenario!!.onActivity {
                marker.x = spot.first
                marker.y = spot.second
            }
            Thread.sleep(phaseMs)
        }
        waitForStopControl().click()
        val recording = waitForRecording(30_000, before)
        assertNotNull("no saved recording for the non-repeating screen", recording)

        val result = LoopSampler.analyzeClip(recording!!).result
        // Evidence first: without the clip and the search's own numbers this
        // failure cannot be read (run 50649238561 had no clip to look at).
        recording.copyTo(java.io.File(evidenceDir(), "noloop-source-" + recording.name), overwrite = true)
        java.io.File(evidenceDir(), "noloop-analysis.txt").writeText(
            "duration recording=${recording.name} size=${recording.length()}\n" +
            "candidates:\n" +
            result.candidates.joinToString("\n") {
                "  span=${it.startMs}-${it.endMs} seam=${it.seam}"
            } + "\nbestEffort=${result.bestEffort}\n"
        )
        assertTrue(
            "confident loop reported for a screen that never repeats: ${result.candidates}",
            result.candidates.isEmpty()
        )
        val guess = result.bestEffort
        assertTrue(
            "best-effort guess seam ${guess?.seam} at or above the confident bar",
            guess == null || guess.seam < 0.90
        )
    }

    /**
     * A file the decoder refuses outright. Run 51529889832 showed the
     * emulator's retriever rejecting a still image at setDataSource, which
     * used to throw straight through analyzeClip into the trim screen. The
     * search has nothing to sample here, so it must answer with an empty
     * analysis. (This case was first written for the null-duration arm; that
     * arm is not reachable this way, because a file the retriever rejects
     * throws before any duration is read and a file it accepts has one.)
     */
    @Test
    fun aFileTheDecoderRefusesIsAnEmptyAnalysisNotACrash() {
        val jpeg = File(context.cacheDir, "loop-still.jpg")
        val bmp = Bitmap.createBitmap(
            LoopAnalyzer.GRID_W, LoopAnalyzer.GRID_H, Bitmap.Config.ARGB_8888
        )
        jpeg.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        bmp.recycle()

        // The retriever refuses a still image outright here (run
        // 51529889832: setDataSource failed, status 0x80000000), so the
        // search must answer empty instead of letting that throw reach the
        // trim screen.
        val analysis = LoopSampler.analyzeClip(jpeg)
        assertEquals("a still image was sampled as a clip", 0, analysis.sampledFrames)
        assertEquals(0, analysis.totalFrames)
        assertTrue(
            "a still image produced loop candidates: ${analysis.result.candidates}",
            analysis.result.candidates.isEmpty()
        )
    }

    /** One top-level box: its type, where its payload starts, and where the box ends. */
    private class Box(val type: String, val payloadStart: Int, val end: Int)

    /**
     * The top-level boxes of an MP4, walked by their own size fields.
     *
     * A search for the four bytes "mdat" or "moov" finds them wherever they fall, including inside the
     * media data - and the first version of the test below did exactly that and read the file wrong.
     * Walking by size is the only reading that knows where a box ends.
     */
    private fun topLevelBoxes(bytes: ByteArray): List<Box> {
        val out = ArrayList<Box>()
        var pos = 0
        fun u32(at: Int): Long =
            ((bytes[at].toLong() and 0xFF) shl 24) or
                ((bytes[at + 1].toLong() and 0xFF) shl 16) or
                ((bytes[at + 2].toLong() and 0xFF) shl 8) or
                (bytes[at + 3].toLong() and 0xFF)
        while (pos + 8 <= bytes.size) {
            var size = u32(pos)
            val type = String(bytes, pos + 4, 4, Charsets.ISO_8859_1)
            var header = 8
            if (size == 1L) {
                if (pos + 16 > bytes.size) break
                size = 0
                for (i in 8 until 16) size = (size shl 8) or (bytes[pos + i].toLong() and 0xFF)
                header = 16
            }
            if (size < header) break
            val end = (pos + size).coerceAtMost(bytes.size.toLong()).toInt()
            out.add(Box(type, pos + header, end))
            pos = end
        }
        return out
    }

    /**
     * A recording whose media data is gone but whose index is intact.
     *
     * The box order of these clips is ftyp, moov, free, mdat - the index is at the front - so keeping the
     * head of the file and losing the tail keeps the index and takes the samples. That is the state a
     * recording written to a full disk, or copied while it was still being written, leaves behind: the
     * file still opens and still reports a duration, and no frame can be decoded from it.
     *
     * The cut lands just past the media data's header, so the very first sample is already missing - the
     * search samples from zero and stops at the first frame it cannot decode, and a cut that left the
     * first frames intact would have sampled a third of the clip and failed its own assertion.
     */
    @Test
    fun aRecordingWhoseMediaDataIsGoneIsAnEmptyLoopSearchNotACrash() {
        FrameDecoder.attach(context)
        val whole = File(context.cacheDir, "loop-media-source.mp4")
        TestClips.avClip(whole)
        val bytes = whole.readBytes()
        val boxes = topLevelBoxes(bytes)
        val mdat = boxes.firstOrNull { it.type == "mdat" }
        assertNotNull("the clip has no media data box: ${boxes.map { it.type }}", mdat)
        val keep = mdat!!.payloadStart + 8
        assertTrue("the cut would keep the whole media data", keep < mdat.end)
        val damaged = File(context.cacheDir, "loop-media-gone.mp4")
        damaged.writeBytes(bytes.copyOf(keep))

        assertTrue(
            "the damaged clip does not open, so its index did not survive: ${boxes.map { it.type }}",
            FrameDecoder.durationMs(damaged.absolutePath) > 0L
        )
        val analysis = LoopSampler.analyzeClip(damaged)

        assertEquals("a clip with no media data was sampled as a clip", 0, analysis.sampledFrames)
        assertTrue(
            "a clip with no media data produced loop candidates: ${analysis.result.candidates}",
            analysis.result.candidates.isEmpty()
        )
    }

    /**
     * A recording with no index is an empty search, not a crash.
     *
     * A recorder killed while it is still writing leaves a file with its first boxes and no index: the
     * header is there, the media data is there, and the box that says where the samples sit never got
     * written. That is a file a user can end up with, and opening it must not take the trim screen down.
     *
     * The fixture is built rather than damaged: the real clip's ftyp, then a media data box, and nothing
     * after it. The index is deliberately absent rather than corrupted, because absent is the state the
     * interrupted writer leaves.
     */
    @Test
    fun aRecordingWithNoIndexIsAnEmptySearchNotACrash() {
        val whole = File(context.cacheDir, "no-index-source.mp4")
        TestClips.avClip(whole)
        val bytes = whole.readBytes()
        val boxes = topLevelBoxes(bytes)
        val ftyp = boxes.firstOrNull { it.type == "ftyp" }
        assertNotNull("the clip has no ftyp box: ${boxes.map { it.type }}", ftyp)

        val payload = ByteArray(256) { (it % 251).toByte() }
        val mdat = ByteArray(8 + payload.size)
        val size = mdat.size
        mdat[0] = (size ushr 24).toByte()
        mdat[1] = (size ushr 16).toByte()
        mdat[2] = (size ushr 8).toByte()
        mdat[3] = size.toByte()
        "mdat".toByteArray(Charsets.ISO_8859_1).copyInto(mdat, 4)
        payload.copyInto(mdat, 8)

        val truncated = File(context.cacheDir, "no-index.mp4")
        truncated.writeBytes(bytes.copyOf(ftyp!!.end) + mdat)

        val analysis = LoopSampler.analyzeClip(truncated)

        assertEquals("a recording with no index was sampled as a clip", 0, analysis.sampledFrames)
        assertTrue(
            "a recording with no index produced loop candidates: ${analysis.result.candidates}",
            analysis.result.candidates.isEmpty()
        )
    }

    /**
     * A retriever that has been released throws when it is asked for a frame, and
     * the sampler has to turn that into null: the search treats a missing frame as
     * "nothing to compare" and keeps what it already had, and one frame the decoder
     * refuses must never take the whole recording down.
     *
     * The released retriever is the one state this can be handed that the platform
     * answers by throwing rather than by returning nothing: an empty retriever was
     * tried first and it answers null, which the sampler reaches without its catch
     * ever running.
     */
    @Test
    fun aReleasedRetrieverAnswersNullInsteadOfThrowing() {
        val retriever = MediaMetadataRetriever()
        val clip = File(context.cacheDir, "released-retriever.mp4")
        TestClips.avClip(clip)
        retriever.setDataSource(clip.absolutePath)
        retriever.release()

        assertNull(LoopSampler.sampleGrid(retriever, 0L))
    }

    /**
     * A frame that already arrives at the grid's own size is read without a copy.
     *
     * The decoder can hand back a bitmap that is already 64x36 - a scaled preview,
     * or a clip whose own size matches the grid - and the reduction must read it
     * rather than scale a copy of it.
     */
    @Test
    fun aFrameAlreadyAtTheGridSizeIsReadWithoutACopy() {
        val pixels = IntArray(LoopAnalyzer.GRID_W * LoopAnalyzer.GRID_H) { i ->
            val v = (i % 256)
            (0xFF shl 24) or (v shl 16) or (v shl 8) or v
        }
        val frame = Bitmap.createBitmap(
            pixels, LoopAnalyzer.GRID_W, LoopAnalyzer.GRID_H, Bitmap.Config.ARGB_8888
        )

        val luma = LoopSampler.gridOf(frame)

        assertEquals("the grid is not the size asked for", pixels.size, luma.size)
        assertEquals("the first luma sample is not the pixel's own grey", 0, luma[0].toInt())
        assertEquals("the last luma sample is not the pixel's own grey", (pixels.size - 1) % 256,
            luma[luma.size - 1].toInt() and 0xFF)
    }

    /**
     * The sound options produce real captured audio: with game sound
     * on, a loud sine played by the test app (USAGE_MEDIA, capturable
     * by policy) must land in the MP4 as a non-silent AAC track, and
     * the motion option must leave a populated .motion.csv sidecar.
     * RECORD_AUDIO is granted by the runner script; the emulator runs
     * with its audio backend on (the workflow no longer passes
     * -noaudio). A silent track here means capture policy or the
     * emulator backend failed, not a pass.
     */
    @Test
    fun gameSoundAndMotionAreCaptured() {
        RecordOptions.setSoundEnabled(context, true)
        RecordOptions.setMotionEnabled(context, true)
        val before = recordingsPresent()
        val tone = TestTone()
        startConsentedRecording()
        val stop = waitForStopControl()
        tone.start()
        Thread.sleep(5_000)
        tone.stop()
        stop.click()

        val recording = waitForRecording(30_000, before)
        assertNotNull("no saved recording after stop: " + windowDump(), recording)

        val retriever = MediaMetadataRetriever()
        retriever.setDataSource(recording!!.absolutePath)
        val hasAudio =
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO)
        retriever.release()
        assertEquals("recording has no audio track", "yes", hasAudio)

        val rms = decodeAudioRms(recording)
        assertNotNull("audio track present but undecodable", rms)
        assertTrue(
            "captured audio is silent (RMS $rms); capture policy or emulator backend failed",
            rms!! > 1_000.0
        )

        val sidecar = java.io.File(
            RecordingStore.dir(context),
            recording.nameWithoutExtension + ".motion.csv"
        )
        assertTrue("no motion sidecar next to the recording", sidecar.exists())
        val rows = sidecar.readLines()
        assertTrue("motion sidecar too short: ${rows.size} rows", rows.size > 50)
        assertTrue(
            "motion sidecar first column is not a ms timestamp: ${rows.first()}",
            rows.first().substringBefore(',').toLongOrNull() != null
        )
        sidecar.copyTo(java.io.File(evidenceDir(), sidecar.name), overwrite = true)
        recording.copyTo(
            java.io.File(evidenceDir(), recording.name),
            overwrite = true
        )
    }

    /**
     * The motion overlay must visibly answer movement, not only fill a
     * CSV: synthetic samples go through the same MotionTrace.onSample
     * the sensor feeds (test-only process-local handle, no production
     * command), and the bottom-right dot region of the saved video
     * must change against the calm baseline.
     */
    @Test
    fun motionOverlayRespondsToMovement() {
        RecordOptions.setMotionEnabled(context, true)
        RecordOptions.setDotEnabled(context, true)
        val before = recordingsPresent()
        startConsentedRecording()
        val stop = waitForStopControl()
        Thread.sleep(2_000)
        val trace = ScreenRecordService.activeMotionTrace
        assertNotNull("motion trace not live during recording", trace)
        // Fast enough to dominate the real sensor stream: the emulator
        // pushes its static accelerometer at ~50Hz, and each real sample
        // decays the injected tilt/energy by 0.8 (run 44679335893: 25Hz
        // injection landed a barely-visible 6px shift).
        repeat(200) {
            trace!!.onSample(6f, 6f, 15f)
            Thread.sleep(10)
        }
        stop.click()

        val recording = waitForRecording(30_000, before)
        assertNotNull("no saved recording after stop: " + windowDump(), recording)
        recording!!.copyTo(
            java.io.File(evidenceDir(), recording.name),
            overwrite = true
        )

        val calm = frameAt(
            recording, 1_000_000, MediaMetadataRetriever.OPTION_CLOSEST
        )
        val moved = frameAt(
            recording, 3_500_000, MediaMetadataRetriever.OPTION_CLOSEST
        )
        assertNotNull("no calm baseline frame in recording", calm)
        assertNotNull("no moved frame in recording", moved)
        saveEvidenceBitmap("overlay-calm.png", calm!!)
        saveEvidenceBitmap("overlay-moved.png", moved!!)
        val movedDiff = dotRegionDiff(calm, moved)
        assertTrue(
            "motion overlay did not visibly respond (region diff $movedDiff)",
            movedDiff > 5.0
        )
    }

    /**
     * The shake option must move the recorded picture itself, not draw
     * an indicator: with the motion option (dot) OFF, synthetic samples
     * through the same ShakeModel.onSample the sensor feeds (test-only
     * process-local handle, no production command) must displace the
     * whole frame against the calm baseline, while two calm frames stay
     * put against each other.
     */
    @Test
    fun shakeEffectDisplacesVideo() {
        RecordOptions.setShakeEnabled(context, true)
        val before = recordingsPresent()
        startConsentedRecording()
        val stop = waitForStopControl()
        Thread.sleep(2_000)
        val model = ScreenRecordService.activeShakeModel
        assertNotNull("shake model not live during recording", model)
        // Sustained sideways jolt, fast enough to dominate the real
        // sensor stream (same reasoning as the overlay test).
        repeat(200) {
            model!!.onSample(6f, 9.81f, 3f)
            Thread.sleep(10)
        }
        stop.click()

        val recording = waitForRecording(30_000, before)
        assertNotNull("no saved recording after stop: " + windowDump(), recording)
        recording!!.copyTo(
            java.io.File(evidenceDir(), recording.name),
            overwrite = true
        )

        val calmA = frameAt(
            recording, 1_000_000, MediaMetadataRetriever.OPTION_CLOSEST
        )
        val calmB = frameAt(
            recording, 1_500_000, MediaMetadataRetriever.OPTION_CLOSEST
        )
        val moved = frameAt(
            recording, 3_500_000, MediaMetadataRetriever.OPTION_CLOSEST
        )
        assertNotNull("no calm baseline frame in recording", calmA)
        assertNotNull("no second calm frame in recording", calmB)
        assertNotNull("no shaken frame in recording", moved)
        saveEvidenceBitmap("shake-calm-a.png", calmA!!)
        saveEvidenceBitmap("shake-moved.png", moved!!)
        val stillDiff = meanAbsDiff(calmA, calmB!!)
        val movedDiff = meanAbsDiff(calmA, moved!!)
        assertTrue(
            "shake option did not displace the video " +
                "(moved MAD $movedDiff, still MAD $stillDiff)",
            movedDiff > 5.0 && movedDiff > stillDiff * 3 + 2
        )
    }

    /**
     * The dot is its own toggle: with motion (CSV) on and the dot OFF,
     * the sidecar must still be written while the injected motion must
     * NOT appear in the video's dot region. Mirror image of
     * motionOverlayRespondsToMovement, which proves the same injection
     * is plainly visible when the dot is on.
     */
    @Test
    fun dotToggleHidesDotButKeepsCsv() {
        RecordOptions.setMotionEnabled(context, true)
        RecordOptions.setDotEnabled(context, false)
        val before = recordingsPresent()
        startConsentedRecording()
        val stop = waitForStopControl()
        Thread.sleep(2_000)
        val trace = ScreenRecordService.activeMotionTrace
        assertNotNull("motion trace not live during recording", trace)
        repeat(200) {
            trace!!.onSample(6f, 6f, 15f)
            Thread.sleep(10)
        }
        stop.click()

        val recording = waitForRecording(30_000, before)
        assertNotNull("no saved recording after stop: " + windowDump(), recording)
        recording!!.copyTo(
            java.io.File(evidenceDir(), recording.name),
            overwrite = true
        )

        // The CSV half of the motion option is unaffected by the dot.
        val sidecar = java.io.File(
            RecordingStore.dir(context),
            recording.nameWithoutExtension + ".motion.csv"
        )
        assertTrue("no motion sidecar next to the recording", sidecar.exists())
        assertTrue(
            "motion sidecar too short: ${sidecar.readLines().size} rows",
            sidecar.readLines().size > 50
        )

        val calm = frameAt(
            recording, 1_000_000, MediaMetadataRetriever.OPTION_CLOSEST
        )
        val moved = frameAt(
            recording, 3_500_000, MediaMetadataRetriever.OPTION_CLOSEST
        )
        assertNotNull("no calm baseline frame in recording", calm)
        assertNotNull("no moved frame in recording", moved)
        saveEvidenceBitmap("dot-off-calm.png", calm!!)
        saveEvidenceBitmap("dot-off-moved.png", moved!!)
        val movedDiff = dotRegionDiff(calm, moved)
        assertTrue(
            "dot showed with the dot option off (region diff $movedDiff)",
            movedDiff < 5.0
        )
    }

    /** Mean abs diff inside the region the motion dot travels in. */
    private fun dotRegionDiff(a: Bitmap, b: Bitmap): Double {
        val w = minOf(a.width, b.width)
        val h = minOf(a.height, b.height)
        val x0 = (w * 0.75f).toInt()
        val y0 = (h * 0.73f).toInt()
        val ra = Bitmap.createBitmap(a, x0, y0, w - x0, h - y0)
        val rb = Bitmap.createBitmap(b, x0, y0, w - x0, h - y0)
        return meanAbsDiff(ra, rb)
    }

    /**
     * Decodes the recording's first audio track to PCM and returns its
     * RMS amplitude, or null when no decodable audio track exists.
     */
    private fun decodeAudioRms(file: File): Double? {
        val extractor = MediaExtractor()
        extractor.setDataSource(file.absolutePath)
        var track = -1
        for (i in 0 until extractor.trackCount) {
            val mime = extractor.getTrackFormat(i).getString(MediaFormat.KEY_MIME) ?: ""
            if (mime.startsWith("audio/")) {
                track = i
                break
            }
        }
        if (track < 0) {
            extractor.release()
            return null
        }
        val format = extractor.getTrackFormat(track)
        val mime = format.getString(MediaFormat.KEY_MIME)!!
        extractor.selectTrack(track)
        val decoder = MediaCodec.createDecoderByType(mime)
        decoder.configure(format, null, null, 0)
        decoder.start()
        var sumSquares = 0.0
        var count = 0L
        val info = MediaCodec.BufferInfo()
        var sawEos = false
        val deadline = System.nanoTime() + 10_000_000_000L
        while (!sawEos && System.nanoTime() < deadline) {
            val input = decoder.dequeueInputBuffer(10_000)
            if (input >= 0) {
                val buffer = decoder.getInputBuffer(input)!!
                val size = extractor.readSampleData(buffer, 0)
                if (size < 0) {
                    decoder.queueInputBuffer(
                        input, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM
                    )
                } else {
                    decoder.queueInputBuffer(input, 0, size, extractor.sampleTime, 0)
                    extractor.advance()
                }
            }
            val output = decoder.dequeueOutputBuffer(info, 10_000)
            if (output >= 0) {
                val pcm = decoder.getOutputBuffer(output)
                if (pcm != null && info.size > 0) {
                    pcm.order(java.nio.ByteOrder.LITTLE_ENDIAN)
                    while (pcm.remaining() >= 2) {
                        val s = pcm.short.toInt()
                        sumSquares += s.toDouble() * s
                        count++
                    }
                }
                decoder.releaseOutputBuffer(output, false)
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) sawEos = true
            }
        }
        decoder.stop()
        decoder.release()
        extractor.release()
        if (count == 0L) return null
        return kotlin.math.sqrt(sumSquares / count)
    }

    /**
     * A loud 440Hz sine on USAGE_MEDIA from the test app: exactly the
     * kind of playback a consented recorder may capture. MODE_STATIC
     * with an infinite loop keeps it playing with no feeding thread.
     */
    private class TestTone {
        private var track: android.media.AudioTrack? = null

        fun start() {
            val frames = SAMPLE_RATE / 2 // 0.5s per loop
            val pcm = ShortArray(frames) {
                (Math.sin(2.0 * Math.PI * 440.0 * it / SAMPLE_RATE) * AMPLITUDE).toInt().toShort()
            }
            val at = android.media.AudioTrack.Builder()
                .setAudioAttributes(
                    android.media.AudioAttributes.Builder()
                        .setUsage(android.media.AudioAttributes.USAGE_MEDIA)
                        .setContentType(android.media.AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build()
                )
                .setAudioFormat(
                    android.media.AudioFormat.Builder()
                        .setSampleRate(SAMPLE_RATE)
                        .setEncoding(android.media.AudioFormat.ENCODING_PCM_16BIT)
                        .setChannelMask(android.media.AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setBufferSizeInBytes(pcm.size * 2)
                .setTransferMode(android.media.AudioTrack.MODE_STATIC)
                .build()
            at.write(pcm, 0, pcm.size)
            at.setLoopPoints(0, frames, -1)
            at.play()
            track = at
        }

        fun stop() {
            try {
                track?.stop()
            } catch (_: Exception) {
            }
            try {
                track?.release()
            } catch (_: Exception) {
            }
            track = null
        }

        companion object {
            private const val SAMPLE_RATE = 44_100
            private const val AMPLITUDE = 20_000
        }
    }

    private fun recordStatusStates(): MutableList<String> {
        val states = java.util.Collections.synchronizedList(mutableListOf<String>())
        val filter = IntentFilter(ScreenRecordService.ACTION_STATUS)
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                i.getStringExtra(ScreenRecordService.EXTRA_STATE)?.let { states.add(it) }
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("DEPRECATION")
            context.registerReceiver(receiver, filter)
        }
        return states
    }

    private fun waitForState(
        states: MutableList<String>, wanted: String, timeoutMs: Long
    ): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            synchronized(states) {
                if (states.contains(wanted)) return true
            }
            Thread.sleep(200)
        }
        return false
    }

    private fun videoDims(file: File): Pair<Int, Int> {
        val retriever = MediaMetadataRetriever()
        retriever.setDataSource(file.absolutePath)
        val w = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)!!.toInt()
        val h = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)!!.toInt()
        retriever.release()
        return w to h
    }

    private fun frameAt(
        file: File,
        frameUs: Long,
        option: Int = MediaMetadataRetriever.OPTION_CLOSEST_SYNC
    ): Bitmap? {
        val retriever = MediaMetadataRetriever()
        retriever.setDataSource(file.absolutePath)
        val frame = retriever.getFrameAtTime(frameUs, option)
        retriever.release()
        return frame
    }

    /**
     * Mean absolute luma difference between the cropped frame and the
     * full frame's band starting at [offsetY]. Both frames are decoded
     * at the same width and the cropped height is exactly the full
     * height minus the two bands, so pixels map one to one; sampled on
     * a coarse grid.
     */
    private fun meanAbsDiff(a: Bitmap, b: Bitmap): Double {
        val w = minOf(a.width, b.width)
        val h = minOf(a.height, b.height)
        val pa = IntArray(w * h)
        val pb = IntArray(w * h)
        a.getPixels(pa, 0, w, 0, 0, w, h)
        b.getPixels(pb, 0, w, 0, 0, w, h)
        var sum = 0L
        for (i in 0 until w * h) {
            val da = pa[i]
            val db = pb[i]
            sum += (kotlin.math.abs((da shr 16 and 0xFF) - (db shr 16 and 0xFF)) +
                kotlin.math.abs((da shr 8 and 0xFF) - (db shr 8 and 0xFF)) +
                kotlin.math.abs((da and 0xFF) - (db and 0xFF))) / 3
        }
        return sum.toDouble() / (w * h)
    }

    private fun saveEvidenceBitmap(name: String, bmp: Bitmap) {
        val out = java.io.File(evidenceDir(), name)
        java.io.FileOutputStream(out).use {
            bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
        }
    }

    private fun bandDifference(full: Bitmap, offsetY: Int, cropped: Bitmap): Double {
        var sum = 0L
        var count = 0
        var y = 0
        while (y < cropped.height) {
            var x = 0
            while (x < cropped.width) {
                val a = full.getPixel(x, offsetY + y)
                val b = cropped.getPixel(x, y)
                val la = ((a shr 16 and 0xFF) + (a shr 8 and 0xFF) + (a and 0xFF)) / 3
                val lb = ((b shr 16 and 0xFF) + (b shr 8 and 0xFF) + (b and 0xFF)) / 3
                sum += kotlin.math.abs(la - lb)
                count++
                x += 61
            }
            y += 61
        }
        return if (count == 0) 255.0 else sum.toDouble() / count
    }

    private fun startConsentedRecording() {
        launchMain()
        clickAppButton("Screen recording")
        startCapture()
        // Prefer whole-screen capture when the picker offers it, then accept.
        clickFirstSystemOption(10_000, "Entire screen")
        val accepted = clickFirstSystemOption(30_000, "Share screen", "Start now", "START NOW")
        assertTrue("consent dialog never appeared or had no accept button: " + windowDump(), accepted)
    }

    /**
     * The third stale anchor in this class. "Screen recording" only opens the
     * options screen; the system consent intent is created when RECORD SCREEN
     * is pressed. Without this click every test here waited 30s for a dialog
     * the app had never asked for, and the failure read like a harness problem.
     * Run 50640295311 photographed it from inside the test: the options screen
     * with RECORD SCREEN untouched, 30s later.
     */
    private fun startCapture() {
        clickAppButton("Record screen")
    }

    private fun waitForStopControl(): androidx.test.uiautomator.UiObject2 {
        // The record button becomes the stop control once the session runs.
        val stop = device.wait(
            Until.findObject(By.text(Pattern.compile("stop recording", Pattern.CASE_INSENSITIVE))),
            30_000
        )
        assertNotNull("stop control never appeared; recording did not start: " + windowDump(), stop)
        return stop!!
    }

    /**
     * Container, size, dimensions and a decodable, non-blank frame at
     * [frameUs]; also that no in-progress file leaked into the list.
     */
    private fun assertPlayableVideo(recording: File, frameUs: Long, what: String) {
        assertTrue("$what recording suspiciously small: ${recording.length()}",
            recording.length() > 10_000)
        assertNull("active marker must clear after stop", RecordingStore.activeName(context))

        // Container sanity: ISO BMFF 'ftyp' box near the start.
        val head = ByteArray(12)
        recording.inputStream().use { it.read(head) }
        assertEquals("ftyp", String(head, 4, 4))

        val retriever = MediaMetadataRetriever()
        retriever.setDataSource(recording.absolutePath)
        val width = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull()
        val height = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull()
        assertTrue("no video dimensions in $recording", (width ?: 0) >= 200 && (height ?: 0) >= 200)
        val frame: Bitmap? = retriever.getFrameAtTime(frameUs)
        assertNotNull("$what: no decodable frame at ${frameUs}us", frame)
        assertTrue("$what: frame looks uniform (blank capture?)", frameHasContent(frame!!))
        retriever.release()
    }

    private fun assertElapsed(recording: File, minimumMs: Long, maximumMs: Long, what: String) {
        val retriever = MediaMetadataRetriever()
        retriever.setDataSource(recording.absolutePath)
        val durationMs =
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
        retriever.release()
        assertTrue(
            "$what: duration ${durationMs}ms shorter than the recorded window (${minimumMs}ms min)",
            (durationMs ?: 0) >= minimumMs
        )
        assertTrue(
            "$what: duration ${durationMs}ms far beyond the recorded window (${maximumMs}ms max)",
            (durationMs ?: Long.MAX_VALUE) <= maximumMs
        )
    }

    private fun evidenceDir(): File {
        val dir = context.getExternalFilesDir("recordings-evidence")!!
        dir.mkdirs()
        return dir
    }

    private fun copyEvidence(recording: File, frameName: String, frameUs: Long) {
        val evidence = evidenceDir()
        recording.copyTo(File(evidence, recording.name), overwrite = true)
        val retriever = MediaMetadataRetriever()
        retriever.setDataSource(recording.absolutePath)
        val frame = retriever.getFrameAtTime(frameUs)
        if (frame != null) {
            File(evidence, frameName).outputStream().use {
                frame.compress(Bitmap.CompressFormat.PNG, 100, it)
            }
        }
        retriever.release()
    }

    private fun launchMain() {
        // ActivityScenario (the pattern the other instrumented tests use
        // successfully on this emulator) reliably brings the activity to
        // the front; a raw context.startActivity raced the launcher and
        // the activity never became visible (run 44368283083).
        scenario = ActivityScenario.launch(MainActivity::class.java)
        // The anchor is the screen-recording button, not a fixed phrase: the main
        // screen's labels have been renamed before (this waited on "run capture",
        // which the app no longer shows, and every test in the class then failed
        // on "app did not come to the front" while the app was up and fine).
        assertNotNull(
            "app did not come to the front: " + windowDump(),
            device.wait(
                Until.findObject(By.text(Pattern.compile("screen recording", Pattern.CASE_INSENSITIVE))),
                30_000
            )
        )
    }

    // The main screen's buttons are "Screen recording" and "Camera". This test
    // used to click "Record screen", a label the app no longer shows, so every
    // test in the class failed on a button that could not be found.
    private fun clickAppButton(label: String) {
        val obj = device.wait(
            Until.findObject(
                By.text(Pattern.compile(Pattern.quote(label), Pattern.CASE_INSENSITIVE))
            ), 15_000
        )
        assertNotNull("button '$label' not found: " + windowDump(), obj)
        obj!!.click()
    }

    private fun clickFirstSystemOption(timeoutMs: Long, vararg labels: String): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            for (label in labels) {
                val obj = device.findObject(
                    By.text(Pattern.compile(Pattern.quote(label), Pattern.CASE_INSENSITIVE))
                )
                if (obj != null) {
                    obj.click()
                    return true
                }
                // Some dialog buttons are all-caps renderings of mixed-case
                // labels; match case-insensitively through the description.
                val ci = device.findObjects(By.clazz("android.widget.Button"))
                    .firstOrNull { it.text?.equals(label, ignoreCase = true) == true }
                if (ci != null) {
                    ci.click()
                    return true
                }
            }
            Thread.sleep(500)
        }
        return false
    }

    /**
     * Recordings from earlier tests stay in the store, so "the newest
     * file" is only this test's recording once the service has moved
     * its .part into place. Snapshot the names present before the
     * recording starts and wait for a NEW non-empty name; polling the
     * newest file raced the finalize step and returned an earlier
     * test's clip (run 44455167131 analyzed the tick-counter recording
     * instead of the marker cycle).
     */
    private fun recordingsPresent(): Set<String> =
        RecordingStore.list(context).map { it.name }.toSet()

    private fun waitForRecording(timeoutMs: Long, before: Set<String>): File? {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            val fresh = RecordingStore.list(context).firstOrNull {
                it.name !in before && it.length() > 0
            }
            if (fresh != null) return fresh
            Thread.sleep(500)
        }
        return null
    }

    private fun frameHasContent(frame: Bitmap): Boolean {
        var min = 255
        var max = 0
        var x = 0
        while (x < frame.width) {
            var y = 0
            while (y < frame.height) {
                val p = frame.getPixel(x, y)
                val luma = ((p shr 16 and 0xFF) + (p shr 8 and 0xFF) + (p and 0xFF)) / 3
                if (luma < min) min = luma
                if (luma > max) max = luma
                y += 37
            }
            x += 37
        }
        return max - min > 32
    }

    private fun windowDump(): String {
        val dump = File(context.cacheDir, "window-dump.xml")
        return try {
            device.dumpWindowHierarchy(dump)
            dump.readText().take(4_000)
        } catch (e: Exception) {
            "window dump unavailable"
        }
    }
}
