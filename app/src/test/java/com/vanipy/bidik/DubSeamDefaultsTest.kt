package com.vanipy.bidik

import android.app.Application
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The two default seams the dub screen ships with: the device list and the muxer.
 *
 * Both are real work - one asks the phone what microphones it has, the other
 * writes the dub - and both are replaced by tests elsewhere. A default left
 * pointing at a stub would pass every one of those tests and fail on a phone, so
 * the defaults are called here for real.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DubSeamDefaultsTest {

    private fun app(): Application = ApplicationProvider.getApplicationContext()

    private fun open(): DubActivity {
        val dir = RecordingStore.dir(app())
        dir.mkdirs()
        val mp4 = File(dir, "take.mp4").apply { writeBytes(ByteArray(2_048) { it.toByte() }) }
        val intent = Intent(app(), DubActivity::class.java)
            .putExtra(DubActivity.EXTRA_SOURCE, mp4.name)
        return Robolectric.buildActivity(DubActivity::class.java, intent).setup().get()
    }

    @Test
    fun theDeviceListComesFromThePhone() {
        val activity = open()

        // Robolectric's audio system reports no input devices, so the list is
        // empty - the point is that the default really asks, rather than the
        // screen holding a stub.
        val devices = activity.deviceDetails(app())

        assertNotNull("the device list seam returned nothing", devices)
        // A JVM reports no input devices, so the list is empty - a default that
        // had been left pointing at a stub would not be.
        assertEquals("the device list seam did not ask the phone: $devices",
            0, devices.size)
    }

    @Test
    fun theMuxerDefaultRefusesASourceWithNoSound() {
        val activity = open()
        val source = File(app().cacheDir, "no-sound.mp4").apply { writeBytes(ByteArray(1_024)) }
        val spool = DubSpool(DubSpool.newFile(File(app().cacheDir, "mux.raw")))
        val target = File(app().cacheDir, "muxed.mp4")

        // The app's own refusal, from its own muxer: a source with no sound and a
        // spool with no frames is a dub with nothing in it.
        try {
            activity.dubMuxer(source, spool, target, false, null)
            org.junit.Assert.fail("the muxer accepted a dub with nothing recorded")
        } catch (e: IllegalArgumentException) {
            assertTrue("the muxer refused for the wrong reason: ${e.message}",
                e.message?.contains("nothing was recorded") == true)
        }
    }
}
