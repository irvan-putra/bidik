package com.vanipy.bidik

import android.Manifest
import android.app.Application
import android.media.MediaRecorder
import android.os.Looper
import android.widget.FrameLayout
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.time.Duration

/**
 * The screen's own loop and the two things that read it: the tape that moves
 * while a clip records, the idle meter that must not be started twice, and the
 * numeral the overlay places when it has no frame layout to place it in.
 *
 * The meter's runner is the real one. Its "running" flag is what the screen
 * asks, and a JVM's microphone never keeps it set, so the tests set it on the
 * runner the screen is holding rather than waiting for a reading that cannot
 * come.
 */
@RunWith(RobolectricTestRunner::class)
class TeleprompterLoopArmsTest {

    private fun app(): Application = ApplicationProvider.getApplicationContext()

    private fun <T> field(activity: TeleprompterActivity, name: String): T {
        val f = TeleprompterActivity::class.java.getDeclaredField(name)
        f.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        return f.get(activity) as T
    }

    private fun setField(activity: TeleprompterActivity, name: String, value: Any?) {
        val f = TeleprompterActivity::class.java.getDeclaredField(name)
        f.isAccessible = true
        f.set(activity, value)
    }

    private fun call(activity: TeleprompterActivity, name: String, vararg args: Any?) {
        val m = TeleprompterActivity::class.java.getDeclaredMethod(
            name, *args.map { if (it is Int) Int::class.javaPrimitiveType!! else Any::class.java }.toTypedArray()
        )
        m.isAccessible = true
        m.invoke(activity, *args)
    }

    private fun screen(): TeleprompterActivity =
        Robolectric.buildActivity(TeleprompterActivity::class.java).setup().get()

    /** A runner the screen holds whose flag says it is reading the microphone. */
    private fun aRunningMeter(activity: TeleprompterActivity): MicLevelRunner {
        val runner = MicLevelRunner(
            MediaRecorder.AudioSource.MIC, MicProbe.SAMPLE_RATE, onState = { }
        )
        val flag = MicLevelRunner::class.java.getDeclaredField("running")
        flag.isAccessible = true
        flag.setBoolean(runner, true)
        setField(activity, "meterRunner", runner)
        return runner
    }

    @Test
    fun theMeterReadsAsRunningWhileItIs() {
        val activity = screen()

        aRunningMeter(activity)

        assertTrue("a running meter did not read as running", activity.isMeterRunningForTest)
    }

    @Test
    fun aMeterThatIsNotRunningReadsAsNotRunning() {
        val activity = screen()
        val runner = MicLevelRunner(
            MediaRecorder.AudioSource.MIC, MicProbe.SAMPLE_RATE, onState = { }
        )
        setField(activity, "meterRunner", runner)

        assertTrue("a meter that never started read as running",
            !activity.isMeterRunningForTest)
    }

    @Test
    fun aFirstStartWithNoMicrophoneSaysWhatToAllow() {
        val activity = screen()

        call(activity, "startIdleMeter")

        assertEquals("allow the microphone to see a level",
            field<TextView>(activity, "meterNote").text.toString())
    }

    /**
     * A runner that is no longer running is not a meter: the next check starts a
     * fresh one instead of keeping a dead one on screen.
     */
    @Test
    fun aDeadMeterIsReplacedByAFreshOne() {
        val activity = screen()
        shadowOf(app()).grantPermissions(Manifest.permission.RECORD_AUDIO)
        val dead = MicLevelRunner(
            MediaRecorder.AudioSource.MIC, MicProbe.SAMPLE_RATE, onState = { }
        )
        setField(activity, "meterRunner", dead)

        call(activity, "startIdleMeter")

        assertTrue("a meter that was not running was kept instead of replaced",
            field<MicLevelRunner?>(activity, "meterRunner") !== dead)
    }

    @Test
    fun aSecondStartLeavesTheRunningMeterAlone() {
        val activity = screen()
        val running = aRunningMeter(activity)

        call(activity, "startIdleMeter")

        assertSame("a second start replaced the meter that was already running",
            running, field<MicLevelRunner?>(activity, "meterRunner"))
    }

    @Test
    fun theNumeralIsPlacedAboveTheBlock() {
        val activity = screen()
        val numeral = field<TextView>(activity, "countdownText")

        call(activity, "applyOverlayGeometry", 0)

        assertTrue("the numeral has no frame layout to be placed in",
            numeral.layoutParams is FrameLayout.LayoutParams)
    }

    @Test
    fun theTapeKeepsTickingWhileTheClipRecords() {
        val activity = screen()
        setField(activity, "recording", true)
        setField(activity, "startedAt", System.currentTimeMillis())
        setField(activity, "clipMs", 20_000L)

        call(activity, "tickTape")
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(150))

        assertTrue("the tape did not tick on", field<Boolean>(activity, "recording"))
        assertTrue(
            "the tape left the recording line alone",
            field<TextView>(activity, "statusLine").text.toString().startsWith("recording - ")
        )
    }
}
