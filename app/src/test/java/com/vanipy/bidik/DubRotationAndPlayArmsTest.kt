package com.vanipy.bidik

import android.Manifest
import android.app.Application
import android.content.Intent
import android.media.MediaMetadataRetriever
import androidx.test.core.app.ApplicationProvider
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * The dub screen's rotation reading, including the file whose rotation metadata
 * is not a number: the screen has to come up upright rather than turn by
 * whatever the last file said.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DubRotationAndPlayArmsTest {

    private fun app(): Application = ApplicationProvider.getApplicationContext()

    private fun <T> field(activity: DubActivity, name: String): T {
        val f = DubActivity::class.java.getDeclaredField(name)
        f.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        return f.get(activity) as T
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

    /** A retriever that says whatever the test tells it to. */
    private class ScriptedRetriever(private val rotation: String?) : MediaMetadataRetriever() {
        override fun setDataSource(path: String) = Unit
        override fun extractMetadata(keyCode: Int): String? = rotation
        override fun release() = Unit
    }

    @Test
    fun aFileWhoseRotationIsNotANumberIsUpright() {
        val activity = open()
        activity.newRetriever = { ScriptedRetriever("sideways") }

        activity.readRotation(File(app().cacheDir, "take.mp4"))

        assertEquals("a rotation that is not a number was turned", 0,
            field<Int>(activity, "rotationDegrees"))
    }
}
