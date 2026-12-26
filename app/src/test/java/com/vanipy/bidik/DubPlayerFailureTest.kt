package com.vanipy.bidik

import android.Manifest
import android.app.Application
import android.content.Intent
import android.media.MediaPlayer
import android.view.Surface
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowMediaPlayer
import java.io.File

/**
 * The dub screen when its player misbehaves: a picture surface the player
 * refuses, a pause that throws, and a surface that will not release.
 *
 * A phone reaches all three - a player that has already been released throws on
 * the next call - and each is a catch that keeps the screen alive. They are the
 * screen's last fully-uncovered lines.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DubPlayerFailureTest {

    /** A player that fails where a released player fails. */
    private class FailingPlayer(
        private val failSurface: Boolean = false,
        private val failPause: Boolean = false
    ) : MediaPlayer() {
        override fun setSurface(surface: Surface?) {
            if (failSurface) throw IllegalStateException("the player was released")
            super.setSurface(surface)
        }

        override fun pause() {
            if (failPause) throw IllegalStateException("the player was released")
            super.pause()
        }
    }

    /** A picture that hands the player a texture without a window. */
    private class PictureWithTexture(ctx: android.content.Context) : android.view.TextureView(ctx) {
        private val texture = android.graphics.SurfaceTexture(0)
        override fun getSurfaceTexture(): android.graphics.SurfaceTexture = texture
    }

    /** A surface that refuses to be released. */
    private class FailingSurface : Surface(android.graphics.SurfaceTexture(0)) {
        override fun release() {
            throw IllegalStateException("the surface was already released")
        }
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
        val mp4 = File(dir, "bidik-20261215-160000.mp4").apply { writeBytes(ByteArray(2_048)) }
        shadowOf(app()).grantPermissions(Manifest.permission.RECORD_AUDIO)
        ShadowMediaPlayer.addMediaInfo(
            org.robolectric.shadows.util.DataSource.toDataSource(mp4.absolutePath),
            ShadowMediaPlayer.MediaInfo(20_000, 0)
        )
        val intent = Intent(app(), DubActivity::class.java)
            .putExtra(DubActivity.EXTRA_SOURCE, mp4.name)
        val activity = Robolectric.buildActivity(DubActivity::class.java, intent).setup().get()
        shadowOf(android.os.Looper.getMainLooper()).idle()
        return activity
    }

    @Test
    fun aPauseThatThrowsStillLeavesTheScreenPaused() {
        val activity = open()
        setField(activity, "player", FailingPlayer(failPause = true))
        setField(activity, "playing", true)

        call(activity, "onPause")
        shadowOf(android.os.Looper.getMainLooper()).idle()

        assertFalse("the screen still thinks it is playing", field<Boolean>(activity, "playing"))
    }

    @Test
    fun aSurfaceThatWillNotReleaseDoesNotStopTheScreenClosing() {
        val activity = open()
        setField(activity, "pictureSurface", FailingSurface())

        call(activity, "onDestroy")

        assertFalse("the screen kept a surface it should have let go",
            field<Any?>(activity, "pictureSurface") != null)
    }

    @Test
    fun aPlayerThatRefusesTheSurfaceIsRecordedAsNotAttached() {
        val activity = open()
        setField(activity, "player", FailingPlayer(failSurface = true))
        setField(activity, "picture", PictureWithTexture(activity))

        val attach = DubActivity::class.java.getDeclaredMethod("attachPicture")
        attach.isAccessible = true
        attach.invoke(activity)

        assertFalse("the screen thinks the picture surface was attached",
            field<Boolean>(activity, "surfaceAttached"))
    }
}
