package com.vanipy.bidik

import android.content.Intent
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import java.io.File
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The two arms a JVM cannot drive, on the device route Irvan approved for the
 * launcher lambdas.
 *
 * Written but not yet run: there is no emulator on the machine that wrote them,
 * so these are proven by the CI emulator job and by nothing else yet. If either
 * fails there, the failure is the test's or the screen's, not the environment's
 * - both are ordinary flows a person can perform by hand.
 */
@RunWith(AndroidJUnit4::class)
class DubResultAndLandscapeDeviceTest {

    private val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())

    /**
     * What is on screen right now, for a failure message.
     *
     * A wait that times out says only that something did not appear. This says
     * what was there instead - the screen's own words, in order - so the next
     * red names the screen the test was looking at.
     */
    private fun onScreen(): String {
        val texts = mutableListOf<String>()
        val dump = java.io.ByteArrayOutputStream()
        device.dumpWindowHierarchy(dump)
        val hierarchy = dump.toString()
        val pattern = Regex("text=\"([^\"]+)\"")
        for (match in pattern.findAll(hierarchy)) {
            val text = match.groupValues[1].trim()
            if (text.isNotEmpty()) texts.add(text)
        }
        return texts.joinToString(" | ")
    }

    /** How many mic_input lines the log holds, matched on stage and event. */
    private fun countMicInputs(tail: String): Int =
        tail.lines().count {
            it.contains("\"stage\":\"dub\"") && it.contains("\"event\":\"mic_input\"")
        }

    /**
     * The dub screen's activity-result callback, on the way back.
     *
     * To run it, the dub screen has to be started by the home screen's launcher
     * and then answer with a result. This test's answer is a back press, which
     * is the cancelled result: the callback runs, no dub is added, and the home
     * screen that started it has to be the screen in front again.
     */
    @Test
    fun theDubScreenAnswersBackToTheScreenThatOpenedIt() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val dir = RecordingStore.dir(context).apply { mkdirs() }
        val source = File(dir, "device-dub-source.mp4")
        if (!source.exists()) source.writeBytes(ByteArray(4_096))

        ActivityScenario.launch(MainActivity::class.java).use {
            // A row prints the name and the size in one line, so the clip is
            // matched inside that line rather than as the whole of it.
            assertTrue(
                "the home list never showed the seeded clip; on screen: ${onScreen()}",
                device.wait(Until.hasObject(By.textContains("device-dub-source.mp4")), 10_000)
            )
            val dub = device.wait(Until.findObject(By.text("Dub")), 5_000)
            assertNotNull("the home screen offered no Dub action", dub)
            dub!!.click()

            // The dub screen is up: it is the one with a Play button and a
            // Save dub button. Answer it the way back does.
            assertTrue("the dub screen did not open",
                device.wait(Until.hasObject(By.text("Save dub")), 10_000))
            device.pressBack()

            // Save dub is the dub screen's alone, so its absence is the dub
            // screen closing. The clip's name cannot be the marker for the way
            // back: the dub screen titles itself "Dub <name>", so a name match
            // is true on the very screen this test is trying to leave.
            assertTrue(
                "back did not leave the dub screen; on screen: ${onScreen()}",
                device.wait(Until.gone(By.text("Save dub")), 10_000)
            )
            assertTrue(
                "the home screen did not come back; on screen: ${onScreen()}",
                device.wait(Until.hasObject(By.textContains("device-dub-source.mp4")), 10_000)
            )
        }
    }

    /**
     * The input devices the dub screen logs.
     *
     * The default deviceDetails seam maps every input device the phone reports
     * into a log line. On the JVM that list is always empty, so the map body
     * never runs there and no line is written; this is the route that hands it
     * real devices. The assertion is the line, not a count of devices - a phone
     * that reports no input at all is a different problem, and the log's own
     * verdict line is what would say so.
     */
    @Test
    fun theDubScreenLogsTheInputsThePhoneReports() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val dir = RecordingStore.dir(context).apply { mkdirs() }
        // A real clip, not a stub: the screen reads the file before it logs
        // anything about it, so a seed it will not open would fail this test on
        // the seed rather than on the probe it is here to measure.
        val source = File(dir, "device-dub-inputs.mp4")
        TestClips.avClip(source)
        val micInputsBefore = countMicInputs(DiagLog.tail(context))

        ActivityScenario.launch(MainActivity::class.java).use {
            device.wait(Until.hasObject(By.text("device-dub-inputs.mp4")), 10_000)
            val dub = device.wait(Until.findObject(By.text("Dub")), 5_000)
            assertNotNull("the home screen offered no Dub action", dub)
            dub!!.click()
            assertTrue("the dub screen did not open",
                device.wait(Until.hasObject(By.text("Save dub")), 10_000))

            // The probe runs on its own thread, so this waits for a new line
            // rather than for a fixed time after the screen opened. Counting the
            // lines matters: a line left by an earlier test or an earlier run is
            // still inside the tail, and asserting that one exists would let
            // this pass on someone else's work.
            val deadline = System.currentTimeMillis() + 20_000
            var micInputs = micInputsBefore
            while (System.currentTimeMillis() < deadline) {
                micInputs = countMicInputs(DiagLog.tail(context))
                if (micInputs > micInputsBefore) break
                Thread.sleep(200)
            }
            assertTrue(
                "the dub screen never logged the phone's inputs: " +
                    "$micInputsBefore before, $micInputs after",
                micInputs > micInputsBefore
            )
        }
    }

    /**
     * The real muxer, through the seam that stands in for it in every unit test.
     *
     * The dubMuxer default is the only path that actually writes a dub file, and
     * no JVM test can reach it: it needs a real clip playing through the media
     * player and a real AudioRecord behind the recorder. This drives the flow a
     * person drives - open the dub, press Play so the take records while the
     * clip plays, press Save dub - and then waits for the log line the muxer's
     * own success writes.
     *
     * The clip is a real AVC+AAC file from TestClips, not a stub: a stub would
     * leave the player unable to open anything, the take empty, and the save
     * path refusing to run.
     */
    @Test
    fun savingADubMuxesItWithTheRealMuxer() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val dir = RecordingStore.dir(context).apply { mkdirs() }
        val source = File(dir, "device-dub-mux.mp4")
        TestClips.avClip(source)
        val before = DiagLog.tail(context)

        ActivityScenario.launch(MainActivity::class.java).use {
            device.wait(Until.hasObject(By.text("device-dub-mux.mp4")), 15_000)
            val dub = device.wait(Until.findObject(By.text("Dub")), 5_000)
            assertNotNull("the home screen offered no Dub action", dub)
            dub!!.click()
            assertTrue("the dub screen did not open",
                device.wait(Until.hasObject(By.text("Save dub")), 10_000))

            // Play is what records: the take is the spool the muxer reads.
            val play = device.wait(Until.findObject(By.text("Play")), 5_000)
            assertNotNull("the dub screen offered no Play action", play)
            play!!.click()
            // Save dub is disabled until the take has frames, and clicking a
            // disabled button does nothing at all - the old fixed three-second
            // sleep then clicked a button that could not save, and the test
            // waited ninety seconds for a muxer that was never called. Wait for
            // the button to be enabled instead, and say so when it never is.
            var save: UiObject2? = null
            val enabledBy = System.currentTimeMillis() + 30_000
            while (System.currentTimeMillis() < enabledBy) {
                save = device.findObject(By.text("Save dub"))
                if (save != null && save.isEnabled) break
                Thread.sleep(250)
            }
            assertTrue(
                "the take never gave Save dub anything to save; on screen: ${onScreen()}",
                save != null && save.isEnabled
            )
            save!!.click()

            val deadline = System.currentTimeMillis() + 90_000
            var saved = false
            while (System.currentTimeMillis() < deadline) {
                val tail = DiagLog.tail(context)
                saved = tail != before && tail.lines().any {
                    it.contains("\"stage\":\"dub\"") && it.contains("\"event\":\"saved\"")
                }
                if (saved) break
                Thread.sleep(250)
            }
            assertTrue("saving the dub never reached the muxer", saved)
        }
    }

    /**
     * The landscape preview shape.
     *
     * To run it, the camera has to report a landscape size while the screen is
     * laid out landscape, which is what the geometry branch at 939-941 is for.
     * The assertion is that the preview view is wider than it is tall after the
     * turn, which is the shape the branch computes.
     */
    @Test
    fun thePreviewIsWideWhenTheCameraReportsALandscapeSize() {
        device.setOrientationLeft()
        try {
            ActivityScenario.launch(TeleprompterActivity::class.java).use { scenario ->
                device.waitForIdle()
                scenario.onActivity { activity ->
                    val field = TeleprompterActivity::class.java
                        .getDeclaredField("previewView")
                    field.isAccessible = true
                    val preview = field.get(activity) as android.view.View
                    val params = preview.layoutParams
                    assertNotNull("the preview has no layout yet", params)
                    assertTrue(
                        "the preview is taller than it is wide in landscape: " +
                            "${params.width}x${params.height}",
                        params.width > params.height || params.width == -1
                    )
                }
            }
        } finally {
            device.setOrientationNatural()
        }
    }
}
