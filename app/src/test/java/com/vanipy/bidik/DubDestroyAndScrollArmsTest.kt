package com.vanipy.bidik

import android.Manifest
import android.app.Application
import android.content.Intent
import android.graphics.SurfaceTexture
import android.os.Looper
import android.view.Surface
import androidx.test.core.app.ApplicationProvider
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * The dub screen letting go, the script scrolled away from where it belongs, a
 * probe aborted between its two readings, and a screen with no meter at all.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DubDestroyAndScrollArmsTest {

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
    fun aScreenWithNoMeterIsNotRunning() {
        val activity = open()
        setField(activity, "meterRunner", null)

        assertFalse("a screen with no meter says one is running",
            activity.isMeterRunningForTest)
    }

    @Test
    fun aScriptScrolledAwayFromItsPlaceIsPutBack() {
        val activity = open()
        setField(activity, "scriptHidden", false)
        val scroll = field<android.widget.ScrollView>(activity, "scriptScroll")
        val prompt = field<android.widget.TextView>(activity, "promptText")
        scroll.layout(0, 0, 600, 300)
        prompt.layout(0, 0, 600, 2_000)
        scroll.scrollTo(0, 120)

        call(activity, "updateScriptScroll")

        assertEquals("the script was left where it did not belong", 0, scroll.scrollY)
    }

    @Test
    fun aProbeAbortedAfterItsFirstReadingStopsThere() {
        val activity = open()
        setField(activity, "camcorderWithoutPlayer", 12_345)
        activity.measureMic = { _, _, _ ->
            setField(activity, "probeAbort", true)
            0
        }
        setField(activity, "probeAbort", false)

        call(activity, "probeWithoutPlayer")
        shadowOf(Looper.getMainLooper()).idle()

        // The camcorder reading never happened: the abort stopped the probe
        // before it got there, so the field still holds the sentinel.
        assertEquals("the probe kept reading after it was aborted", 12_345,
            field<Int>(activity, "camcorderWithoutPlayer"))
    }

    @Test
    fun destroyingTheScreenLetsGoOfTheSurfaceAndTheTake() {
        val activity = open()
        val spool = DubSpool(File(app().cacheDir, "spool.raw"))
        setField(activity, "spool", spool)
        setField(activity, "pictureSurface", Surface(SurfaceTexture(0)))

        val destroy = DubActivity::class.java.getDeclaredMethod("onDestroy")
        destroy.isAccessible = true
        destroy.invoke(activity)
        shadowOf(Looper.getMainLooper()).idle()

        assertNull("the screen kept the picture surface after being destroyed",
            field<Surface?>(activity, "pictureSurface"))
        assertNull("the screen kept the take after being destroyed",
            field<Any?>(activity, "spool"))
    }
}
