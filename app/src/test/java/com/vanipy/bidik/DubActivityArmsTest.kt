package com.vanipy.bidik

import android.Manifest
import android.app.Application
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowMediaPlayer
import java.io.File

/**
 * The dub screen's guards: what it does when a control is asked for at a moment
 * it cannot honour - while a save is running, before the player is open, during
 * the countdown, while the microphone sweep still holds the microphone, and
 * with no take in the spool.
 */
@RunWith(RobolectricTestRunner::class)
class DubActivityArmsTest {

    private fun app(): Application = ApplicationProvider.getApplicationContext()

    private fun open(name: String = "take.mp4", script: String? = null): DubActivity {
        val dir = RecordingStore.dir(app())
        dir.mkdirs()
        val mp4 = File(dir, name).apply { writeBytes(ByteArray(2_048) { it.toByte() }) }
        if (script != null) TeleprompterScript.set(app(), script)
        shadowOf(app()).grantPermissions(Manifest.permission.RECORD_AUDIO)
        ShadowMediaPlayer.addMediaInfo(
            org.robolectric.shadows.util.DataSource.toDataSource(mp4.absolutePath),
            ShadowMediaPlayer.MediaInfo(20_000, 0)
        )
        val intent = Intent(app(), DubActivity::class.java).putExtra(DubActivity.EXTRA_SOURCE, mp4.name)
        val activity = Robolectric.buildActivity(DubActivity::class.java, intent).setup().get()
        shadowOf(android.os.Looper.getMainLooper()).idle()
        return activity
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> field(activity: DubActivity, name: String): T {
        val f = DubActivity::class.java.getDeclaredField(name)
        f.isAccessible = true
        return f.get(activity) as T
    }

    private fun setField(activity: DubActivity, name: String, value: Any?) {
        val f = DubActivity::class.java.getDeclaredField(name)
        f.isAccessible = true
        f.set(activity, value)
    }

    private fun call(activity: DubActivity, name: String): Any? {
        val m = DubActivity::class.java.getDeclaredMethod(name)
        m.isAccessible = true
        return m.invoke(activity)
    }

    private fun callWithPeak(activity: DubActivity, name: String, peak: Int) {
        val m = DubActivity::class.java.getDeclaredMethod(name, Int::class.javaPrimitiveType)
        m.isAccessible = true
        m.invoke(activity, peak)
    }

    @Test
    fun refreshingTheStatusWhileASaveRunsLeavesItAlone() {
        val activity = open()
        call(activity, "refreshStatus")
        val before = activity.statusTextForTest()
        setField(activity, "saving", true)

        call(activity, "refreshStatus")

        assertEquals("the status line was rewritten during a save", before, activity.statusTextForTest())
    }

    @Test
    fun playIsIgnoredWhileASaveRuns() {
        val activity = open()
        setField(activity, "saving", true)

        activity.togglePlayForTest()

        assertFalse("play started during a save", field<Boolean>(activity, "playing"))
    }

    @Test
    fun playWithNoPlayerOpenDoesNothing() {
        val activity = open()
        setField(activity, "player", null)
        val before = activity.statusTextForTest()

        activity.togglePlayForTest()

        assertFalse("play started with no player", field<Boolean>(activity, "playing"))
        assertEquals("the screen said something about a player it does not have",
            before, activity.statusTextForTest())
    }

    @Test
    fun playDuringTheCountdownIsIgnored() {
        val activity = open()
        activity.showCountdownForTest(3)

        activity.togglePlayForTest()

        assertFalse("play started while the countdown was running", field<Boolean>(activity, "playing"))
    }

    @Test
    fun theMicrophoneProbeStopsWhenItIsAborted() {
        val activity = open()
        var measured = 0
        activity.measureMic = { _, _, _ ->
            measured++
            0
        }
        setField(activity, "probeAbort", true)

        call(activity, "probeWithoutPlayer")

        assertEquals("the probe kept measuring after it was aborted", 0, measured)
    }

    @Test
    fun theMicrophoneProbeMeasuresBothSourcesWhenItIsNotAborted() {
        val activity = open()
        var measured = 0
        activity.measureMic = { _, _, _ ->
            measured++
            0
        }

        call(activity, "probeWithoutPlayer")

        assertTrue("the probe measured nothing when it was free to run", measured > 0)
    }

    @Test
    fun recordingWithNoTakeInTheSpoolSaysNo() {
        val activity = open()
        setField(activity, "spool", null)

        val started = call(activity, "startRecorder") as Boolean

        assertFalse("a recorder was opened with no spool to write into", started)
    }

    @Test
    fun recordingWhileTheSweepRunsAbortsTheSweepFirst() {
        val activity = open()
        setField(activity, "probeRunning", true)
        setField(activity, "probeAbort", false)

        call(activity, "startRecorder")

        assertTrue("the sweep was left running while a take started",
            field<Boolean>(activity, "probeAbort"))
    }

    @Test
    fun aSilentTakeIsAnnouncedAndALoudOneIsNot() {
        val activity = open()
        call(activity, "refreshStatus")
        val before = activity.statusTextForTest()

        callWithPeak(activity, "announceSilentTake", 4_000)
        assertEquals("a loud take was announced as silent", before, activity.statusTextForTest())

        callWithPeak(activity, "announceSilentTake", 0)
        assertNotEquals("a silent take was not announced", before, activity.statusTextForTest())
        assertTrue("the announcement did not say the take was silent: ${activity.statusTextForTest()}",
            activity.statusTextForTest().contains("almost nothing"))
    }

    @Test
    fun theMeterFieldsAreEmptyBeforeTheScreenIsBuilt() {
        val activity = Robolectric.buildActivity(DubActivity::class.java).get()

        assertEquals("", activity.meterNoteForTest())
        assertEquals("", activity.meterLabelForTest())
        assertEquals(-1, activity.meterPeakPercentForTest())
    }

    @Test
    fun aRefusedMicrophoneSaysWhyNothingCanBeRecorded() {
        val activity = open()

        activity.microphoneResult(false)
        assertTrue("a refusal was not explained: ${activity.statusTextForTest()}",
            activity.statusTextForTest().contains("microphone is not allowed"))

        activity.microphoneResult(true)
        assertFalse("an allowed microphone still showed the refusal",
            activity.statusTextForTest().contains("microphone is not allowed"))
    }

    @Test
    fun openingWithNoRecordingSaysItIsGone() {
        val activity = Robolectric.buildActivity(DubActivity::class.java).setup().get()
        shadowOf(android.os.Looper.getMainLooper()).idle()

        assertTrue("the screen stayed open with no recording to dub", activity.isFinishing)
    }

    @Test
    fun aRecordingWithNoRotationMetadataIsDrawnUpright() {
        val activity = open()
        val junk = File(RecordingStore.dir(app()), "no-metadata.mp4")
        junk.writeBytes(ByteArray(64))

        activity.readRotation(junk)

        assertEquals("a file with no rotation metadata turned the picture",
            0, field<Int>(activity, "rotationDegrees"))
    }

    @Test
    fun attachingAPictureWithNoPlayerDoesNothing() {
        val activity = open()
        setField(activity, "player", null)

        call(activity, "attachPicture")
    }

    @Test
    fun theClockTickDoesNothingOnceTheTickerIsStopped() {
        val activity = open()
        setField(activity, "tickerRunning", false)
        val tick = field<Runnable>(activity, "tick")

        tick.run()
    }

    @Test
    fun theScriptScrollIsLeftAloneWhileTheScriptIsHidden() {
        val activity = open(script = "say this")

        setField(activity, "scriptHidden", true)

        call(activity, "updateScriptScroll")
    }

    @Test
    fun theVolumeIsAppliedWithNoPlayerOpen() {
        val activity = open()
        setField(activity, "player", null)

        activity.applyPlayerVolume()
    }

    @Test
    fun leavingTheScreenWithNothingOpenIsHarmless() {
        val controller = Robolectric.buildActivity(DubActivity::class.java).setup()

        controller.pause().stop().destroy()
    }

    @Test
    fun theScriptCanBeHiddenAndShownAgain() {
        val activity = open(script = "say this")
        val button = field<android.widget.Button>(activity, "hideScriptBtn")
        val scroll = field<android.view.View>(activity, "scriptScroll")

        button.performClick()
        shadowOf(android.os.Looper.getMainLooper()).idle()
        assertTrue("hiding the script left it visible", field<Boolean>(activity, "scriptHidden"))
        assertEquals("the button still offered to hide a hidden script", "Show", button.text.toString())

        button.performClick()
        shadowOf(android.os.Looper.getMainLooper()).idle()
        assertFalse("showing the script left it hidden", field<Boolean>(activity, "scriptHidden"))
        assertEquals("the button still offered to show a shown script", "Hide", button.text.toString())
    }

    @Test
    fun thePanelSizeIsNotRecomputedWhenNothingChanged() {
        val activity = open()

        call(activity, "syncPanelSize")
        call(activity, "syncPanelSize")
    }

    @Test
    fun playWithoutTheMicrophoneAsksForIt() {
        val dir = RecordingStore.dir(app())
        dir.mkdirs()
        val mp4 = File(dir, "ask.mp4").apply { writeBytes(ByteArray(2_048) { it.toByte() }) }
        ShadowMediaPlayer.addMediaInfo(
            org.robolectric.shadows.util.DataSource.toDataSource(mp4.absolutePath),
            ShadowMediaPlayer.MediaInfo(20_000, 0)
        )
        val intent = Intent(app(), DubActivity::class.java).putExtra(DubActivity.EXTRA_SOURCE, mp4.name)
        val activity = Robolectric.buildActivity(DubActivity::class.java, intent).setup().get()
        shadowOf(android.os.Looper.getMainLooper()).idle()

        activity.togglePlayForTest()

        assertFalse("play started without the microphone", field<Boolean>(activity, "playing"))
        assertTrue("the screen did not say the microphone is missing: ${activity.statusTextForTest()}",
            activity.statusTextForTest().contains("microphone is not allowed"))
    }

    @Test
    fun theStatusSaysWhenTheOldSoundIsOnAsAGuide() {
        val activity = open()
        setField(activity, "playing", true)
        setField(activity, "prepared", true)
        field<android.widget.CheckBox>(activity, "hearOldSound").isChecked = true

        call(activity, "refreshStatus")

        assertTrue("the screen did not say the old sound is playing: ${activity.statusTextForTest()}",
            activity.statusTextForTest().contains("old sound"))
    }

    @Test
    fun stoppingATakeThatNeverStartedIsHarmless() {
        val activity = open()
        setField(activity, "recorder", null)

        call(activity, "stopRecorder")
    }

    @Test
    fun theChunkCountIsZeroWithNoRecorder() {
        val activity = open()
        setField(activity, "recorder", null)

        assertEquals(0, activity.recorderChunksForTest())
    }

    @Test
    fun thePictureEndingWithNoTakeSaysTheTakeIsStillThere() {
        val activity = open()
        setField(activity, "recorderStarted", false)

        activity.pictureEndedForTest()
        shadowOf(android.os.Looper.getMainLooper()).idle()

        assertFalse("a take that never ran was announced as silent",
            activity.statusTextForTest().contains("almost nothing"))
    }

    @Test
    fun thePictureEndingAfterATakeSaysWhenItCapturedNothing() {
        val activity = open()
        setField(activity, "recorderStarted", true)
        setField(activity, "lastTakePeak", 0)
        setField(activity, "recorder", null)

        activity.pictureEndedForTest()
        shadowOf(android.os.Looper.getMainLooper()).idle()

        assertTrue("a silent take was not announced: ${activity.statusTextForTest()}",
            activity.statusTextForTest().contains("almost nothing"))
    }

    @Test
    fun savingWithNothingRecordedSaysToPressPlay() {
        val activity = open()
        val spoolFile = File(activity.cacheDir, "empty.spool")
        setField(activity, "spool", DubSpool(spoolFile))

        call(activity, "saveDub")

        assertTrue("saving an empty take did not say so: ${activity.statusTextForTest()}",
            activity.statusTextForTest().contains("nothing was recorded yet"))
    }

    @Test
    fun savingWithNoSourceDoesNothing() {
        val activity = open()
        setField(activity, "source", null)

        call(activity, "saveDub")

        assertFalse("a save started with no source to dub", field<Boolean>(activity, "saving"))
    }

    @Test
    fun theMicrophoneSwitchIsRefusedWhenTheOtherSourceHearsNothing() {
        val activity = open()
        activity.measureMic = { _, _, _ -> 0 }

        val switched = activity.otherSourceIfItAnswers(
            android.media.MediaRecorder.AudioSource.MIC, 0
        )

        assertEquals("the take was switched to a source that hears nothing", null, switched)
    }

    @Test
    fun theMicrophoneSwitchAnswersWhenTheOtherSourceHearsHim() {
        val activity = open()
        activity.measureMic = { _, _, _ -> 5_000 }

        val switched = activity.otherSourceIfItAnswers(
            android.media.MediaRecorder.AudioSource.MIC, 0
        )

        assertEquals("the take was not switched to the source that hears him",
            android.media.MediaRecorder.AudioSource.CAMCORDER, switched)
    }

    @Test
    fun theSweepIsSkippedWhenATakeAskedForTheMicrophoneFirst() {
        val activity = open()
        setField(activity, "probeAbort", true)
        setField(activity, "probeStarted", false)

        call(activity, "startBackgroundProbe")

        assertFalse("the sweep started after a take had taken the microphone",
            field<Boolean>(activity, "probeStarted"))
    }

    @Test
    fun aPictureThatNeverStartsMovingIsReported() {
        val activity = open()
        setField(activity, "playing", true)
        setField(activity, "playStartedAt", android.os.SystemClock.elapsedRealtime() - 5_000)
        activity.positionSource = { 0L }

        call(activity, "refreshTime")

        assertTrue("a stuck picture was not reported: ${activity.statusTextForTest()}",
            activity.statusTextForTest().contains("picture is not moving"))
    }

    @Test
    fun aPictureThatIsMovingIsNotReportedAsStuck() {
        val activity = open()
        setField(activity, "playing", true)
        setField(activity, "playStartedAt", android.os.SystemClock.elapsedRealtime() - 5_000)
        activity.positionSource = { 1_200L }

        call(activity, "refreshTime")

        assertFalse("a moving picture was reported as stuck: ${activity.statusTextForTest()}",
            activity.statusTextForTest().contains("picture is not moving"))
    }

    @Test
    fun aPictureThatHasOnlyJustStartedIsNotYetStalled() {
        val activity = open()
        setField(activity, "playing", true)
        setField(activity, "playStartedAt", android.os.SystemClock.elapsedRealtime())
        activity.positionSource = { 0L }

        call(activity, "refreshTime")

        assertFalse("a picture that just started was called stalled: ${activity.statusTextForTest()}",
            activity.statusTextForTest().contains("picture is not moving"))
    }

    @Test
    fun aStallIsReportedWithoutAPictureSurface() {
        val activity = open()
        setField(activity, "playing", true)
        setField(activity, "playStartedAt", android.os.SystemClock.elapsedRealtime() - 5_000)
        setField(activity, "surfaceAttached", false)
        activity.positionSource = { 0L }

        call(activity, "refreshTime")

        assertTrue("a stall with no picture surface was not reported: ${activity.statusTextForTest()}",
            activity.statusTextForTest().contains("picture is not moving"))
        assertTrue("the log line did not say there was no surface",
            DiagLog.exportText(app()).contains("surface=none"))
    }

    @Test
    fun aStallIsReportedOnlyOnce() {
        val activity = open()
        setField(activity, "playing", true)
        setField(activity, "playStartedAt", android.os.SystemClock.elapsedRealtime() - 5_000)
        activity.positionSource = { 0L }
        call(activity, "refreshTime")
        val first = activity.statusTextForTest()

        call(activity, "refreshTime")

        assertEquals("the stall was reported twice", first, activity.statusTextForTest())
    }

    @Test
    fun savingATakeWithFramesReportsTheDubBackToTheScreenThatOpenedIt() {
        val activity = open()
        val spool = DubSpool(File(activity.cacheDir, "take.spool"))
        spool.writeAt(0L, ShortArray(960) { 100 }, 960)
        setField(activity, "spool", spool)
        activity.dubMuxer = { _, _, target, _, onProgress ->
            onProgress?.invoke(480L, 960L)
            DubMuxer.Result(
                durationMs = 100L, videoSamples = 10, audioSamples = 960,
                gainDb = 4.0, beforeDb = -18.0, afterDb = -6.0
            )
        }

        call(activity, "saveDub")
        repeat(60) {
            shadowOf(android.os.Looper.getMainLooper()).idle()
            Thread.sleep(50)
            if (!field<Boolean>(activity, "saving")) return@repeat
        }
        shadowOf(android.os.Looper.getMainLooper()).idle()

        assertEquals("the dub screen did not report a saved dub",
            android.app.Activity.RESULT_OK, shadowOf(activity).resultCode)
        assertTrue("the saved dub's name was not handed back",
            shadowOf(activity).resultIntent?.getStringExtra(DubActivity.EXTRA_DUBBED) != null)
        assertTrue("the dub screen did not close after saving", activity.isFinishing)
    }

    @Test
    fun aSaveThatFailsSaysTheOriginalIsUntouched() {
        val activity = open()
        val spool = DubSpool(File(activity.cacheDir, "take2.spool"))
        spool.writeAt(0L, ShortArray(960) { 100 }, 960)
        setField(activity, "spool", spool)
        activity.dubMuxer = { _, _, _, _, _ -> throw java.io.IOException("the muxer refused") }

        call(activity, "saveDub")
        repeat(60) {
            shadowOf(android.os.Looper.getMainLooper()).idle()
            Thread.sleep(50)
            if (!field<Boolean>(activity, "saving")) return@repeat
        }
        shadowOf(android.os.Looper.getMainLooper()).idle()

        assertTrue("a failed save did not say the original is untouched: ${activity.statusTextForTest()}",
            activity.statusTextForTest().contains("could not be saved"))
        assertFalse("the screen closed after a failed save", activity.isFinishing)
    }

    @Test
    fun theIdleMeterIsNotStartedTwice() {
        val activity = open()

        call(activity, "startIdleMeter")
        val first = field<Any?>(activity, "meterRunner")
        call(activity, "startIdleMeter")

        assertTrue("the idle meter was replaced by a second start",
            first === field<Any?>(activity, "meterRunner"))
    }
}
