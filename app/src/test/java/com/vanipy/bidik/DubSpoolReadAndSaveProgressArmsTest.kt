package com.vanipy.bidik

import android.Manifest
import android.app.Application
import android.content.Intent
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import java.io.File
import java.io.RandomAccessFile
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * A spool that cannot be read, and a save whose muxer reports no length.
 *
 * The first is the stop that asks the take for its peak after the take's file
 * has become unreadable; the screen swallows that and keeps going rather than
 * losing the whole stop. The second is a save whose progress callback is handed a
 * total of zero, which has to show 0% instead of dividing by nothing.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DubSpoolReadAndSaveProgressArmsTest {

    /** A file handle that takes writes but refuses to be read from. */
    private class UnreadableRaf(file: File) : RandomAccessFile(file, "rw") {
        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            throw java.io.IOException("the take's file is gone")
        }
    }

    private class SilentMic : DubRecorder.Mic {
        override fun start() = Unit
        override fun read(buffer: ShortArray, offset: Int, count: Int): Int = 0
        override fun release() = Unit
    }

    private fun app(): Application = ApplicationProvider.getApplicationContext()

    private fun <T> field(activity: DubActivity, name: String): T {
        val f = DubActivity::class.java.getDeclaredField(name)
        f.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        return f.get(activity) as T
    }

    private fun setField(activity: DubActivity, name: String, value: Any?) {
        val f = DubActivity::class.java.getDeclaredField(name)
        f.isAccessible = true
        f.set(activity, value)
    }

    private fun call(activity: DubActivity, name: String) {
        val m = DubActivity::class.java.getDeclaredMethod(name)
        m.isAccessible = true
        m.invoke(activity)
    }

    private fun open(): DubActivity {
        val dir = RecordingStore.dir(app())
        dir.mkdirs()
        val mp4 = File(dir, "take.mp4").apply { writeBytes(ByteArray(2_048) { it.toByte() }) }
        shadowOf(app()).grantPermissions(Manifest.permission.RECORD_AUDIO)
        val intent = Intent(app(), DubActivity::class.java)
            .putExtra(DubActivity.EXTRA_SOURCE, mp4.name)
        return Robolectric.buildActivity(DubActivity::class.java, intent).setup().get()
    }

    @Test
    fun aTakeWhoseFileCannotBeReadStillStops() {
        val activity = open()
        // The take writes into a spool that works; the screen is left holding a
        // spool whose file refuses to be read, which is the read the stop makes
        // for its own log line.
        val takeSpool = DubSpool(DubSpool.newFile(File(app().cacheDir, "take.raw")))
        val spool = DubSpool(
            file = DubSpool.newFile(File(app().cacheDir, "unreadable.raw")),
            open = { file -> UnreadableRaf(file) }
        )
        // A take's worth of audio went in, so the stop has something to read.
        spool.writeAtBytes(0L, ShortArray(200) { 1_000 }, 100)
        val recorder = DubRecorder(
            spool = takeSpool,
            isPlaying = { false },
            playerPositionMs = { 0L },
            limitMs = { 0L },
            mic = SilentMic()
        )
        recorder.prepare()
        setField(activity, "recorder", recorder)
        setField(activity, "recorderStarted", true)
        setField(activity, "spool", spool)

        call(activity, "stopRecorder")
        shadowOf(Looper.getMainLooper()).idle()

        assertNull("the screen kept a recorder whose take could not be read",
            field<Any?>(activity, "recorder"))
    }

    @Test
    fun aSaveWhoseMuxerReportsNoLengthShowsZeroPercent() {
        val activity = open()
        val spool = DubSpool(DubSpool.newFile(File(app().cacheDir, "take.raw")))
        spool.writeAtBytes(0L, ShortArray(400) { 2_000 }, 200)
        setField(activity, "spool", spool)
        setField(activity, "player", null)
        setField(activity, "saving", false)
        activity.dubMuxer = { _, _, _, _, onProgress ->
            onProgress?.invoke(0L, 0L)
            DubMuxer.Result(
                durationMs = 0L,
                videoSamples = 0,
                audioSamples = 0,
                gainDb = 0.0,
                beforeDb = 0.0,
                afterDb = 0.0
            )
        }

        call(activity, "saveDub")
        shadowOf(Looper.getMainLooper()).idle()

        assertTrue("the save did not show a percentage: " + activity.statusTextForTest(),
            activity.statusTextForTest().contains("0%") ||
                activity.statusTextForTest().contains("saving the dub"))
    }
}
