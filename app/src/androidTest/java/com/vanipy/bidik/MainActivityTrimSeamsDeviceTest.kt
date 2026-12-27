package com.vanipy.bidik

import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The home screen's five device-only seam defaults that nothing has run yet:
 * one preview frame, the container's sync points, one coarse grid, the copy-cut
 * export and the frame-exact export.
 *
 * Each of them decodes or copies a real video, which a JVM cannot do, so every
 * unit test hands the screen its own version and the defaults only ever run on
 * a phone. Nothing here overrides a seam.
 *
 * Written without an emulator to hand: the CI emulator job is what proves it.
 */
@RunWith(AndroidJUnit4::class)
class MainActivityTrimSeamsDeviceTest {

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    private fun dir(): File {
        val d = File(context.getExternalFilesDir("mp4-evidence"), "main-seams")
        d.mkdirs()
        return d
    }

    private fun clip(name: String): File =
        File(dir(), name).apply { TestClips.avClip(this) }

    private fun screen(): MainActivity {
        val scenario = ActivityScenario.launch(MainActivity::class.java)
        lateinit var activity: MainActivity
        scenario.onActivity { activity = it }
        return activity
    }

    @Test
    fun onePreviewFrameIsDecodedFromARealClip() {
        val activity = screen()
        val source = clip("preview.mp4")

        val frame = activity.previewFrame(source, 500L, 320)

        assertNotNull("the default decoded no frame", frame)
        assertTrue("the frame is empty", frame!!.width > 0 && frame.height > 0)
    }

    @Test
    fun theContainersSyncPointsAreReadFromARealClip() {
        val activity = screen()
        val source = clip("sync.mp4")

        val points = activity.syncPoints(source)

        assertNotNull("the default returned no sync points", points)
        assertTrue("a real clip must have at least one sync point", points.isNotEmpty())
    }

    @Test
    fun oneCoarseGridIsTakenFromARealClip() {
        val activity = screen()
        val source = clip("grid.mp4")

        val grid = activity.seamGrid(source, 500L)

        assertNotNull("the default returned no grid", grid)
        assertTrue(
            "a grid must hold one byte per cell: ${grid!!.size}",
            grid.size == LoopAnalyzer.GRID_W * LoopAnalyzer.GRID_H
        )
    }

    @Test
    fun theCopyCutWritesARealFile() {
        val activity = screen()
        val source = clip("cut.mp4")
        val target = File(dir(), "cut-out.mp4").apply { delete() }

        val result = activity.trimMp4(source, 0L, 1_000L, target, { false }, ExportProgress("cut"))

        assertTrue("the copy-cut wrote nothing", target.length() > 0)
        assertTrue("the copy-cut reported no video: ${result.videoSamples}", result.videoSamples > 0)
    }

    @Test
    fun theFrameExactCutWritesARealFile() {
        val activity = screen()
        val source = clip("exact.mp4")
        val target = File(dir(), "exact-out.mp4").apply { delete() }
        val frames = mutableListOf<Pair<Int, Int>>()

        val result = activity.trimMp4Exact(
            source, 0L, 1_000L, target, { false }, ExportProgress("exact")
        ) { frame, total -> frames.add(frame to total) }

        assertTrue("the exact cut wrote nothing", target.length() > 0)
        assertTrue("the exact cut reported no video: ${result.videoSamples}", result.videoSamples > 0)
    }
}
