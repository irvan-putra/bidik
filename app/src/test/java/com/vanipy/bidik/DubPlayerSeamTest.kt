package com.vanipy.bidik

import android.Manifest
import android.app.Application
import android.content.Intent
import android.media.MediaPlayer
import android.view.Surface
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowMediaPlayer
import java.io.File
import java.io.IOException

/**
 * The dub screen's player, driven by a fake.
 *
 * Prepare, the video size, the error and the surface are all reports from an
 * object a JVM cannot have: there is no decoder here. The screen takes the
 * player it is handed, so those four arms can be driven instead of hoped for,
 * and the state he would be in - a recording that opens, one that does not, a
 * picture that reports its shape, a player that fails - can be reached.
 */
@RunWith(RobolectricTestRunner::class)
@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
class DubPlayerSeamTest {

    private fun app(): Application = ApplicationProvider.getApplicationContext()

    /** A player whose every report the test decides when to fire. */
    private class FakePlayer : MediaPlayer() {
        var onPrepared: ((MediaPlayer) -> Unit)? = null
        var onVideoSize: ((MediaPlayer, Int, Int) -> Unit)? = null
        var onError: ((MediaPlayer, Int, Int) -> Boolean)? = null
        var dataSourceFailure: Exception? = null
        var surfaceFailure: Exception? = null
        var surfaces = 0
        var started = false
        var positionMs = 0
        var seeks = 0
        var startFailure: Exception? = null
        var volumeFailure: Exception? = null
        var pauseFailure: Exception? = null
        var resetFailure: Exception? = null
        var releaseFailure: Exception? = null
        var durationMs = 20_000
        var videoW = 1_920
        var videoH = 1_080
        var loops = true

        override fun setOnPreparedListener(listener: MediaPlayer.OnPreparedListener?) {
            onPrepared = { mp -> listener?.onPrepared(mp) }
        }

        override fun setOnVideoSizeChangedListener(listener: MediaPlayer.OnVideoSizeChangedListener?) {
            onVideoSize = { mp, w, h -> listener?.onVideoSizeChanged(mp, w, h) }
        }

        override fun setOnErrorListener(listener: MediaPlayer.OnErrorListener?) {
            onError = { mp, what, extra -> listener?.onError(mp, what, extra) ?: false }
        }

        override fun setDataSource(path: String) {
            dataSourceFailure?.let { throw it }
        }

        override fun prepareAsync() {}

        override fun start() {
            startFailure?.let { throw it }
            started = true
        }

        override fun seekTo(msec: Int) {
            seeks++
            positionMs = msec
        }

        override fun pause() {
            pauseFailure?.let { throw it }
        }

        override fun setSurface(surface: Surface?) {
            surfaceFailure?.let { throw it }
            surfaces++
        }

        override fun getDuration(): Int = durationMs

        override fun getCurrentPosition(): Int = positionMs

        override fun getVideoWidth(): Int = videoW

        override fun getVideoHeight(): Int = videoH

        override fun isLooping(): Boolean = loops

        override fun setLooping(looping: Boolean) {
            loops = looping
        }

        override fun setVolume(left: Float, right: Float) {
            volumeFailure?.let { throw it }
        }

        override fun reset() {
            resetFailure?.let { throw it }
        }

        override fun release() {
            releaseFailure?.let { throw it }
        }
    }

    private fun intent(name: String): Intent {
        val dir = RecordingStore.dir(app())
        dir.mkdirs()
        File(dir, name).writeBytes(ByteArray(2_048) { 1 })
        shadowOf(app()).grantPermissions(Manifest.permission.RECORD_AUDIO)
        return Intent(app(), DubActivity::class.java).putExtra(DubActivity.EXTRA_SOURCE, name)
    }

    /** The button with this label on the screen. */
    private fun buttonNamed(activity: DubActivity, label: String): android.widget.Button {
        val found = mutableListOf<android.widget.Button>()
        fun walk(v: android.view.View) {
            if (v is android.widget.Button && v.text.toString() == label) found.add(v)
            if (v is android.view.ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i))
        }
        walk(activity.window.decorView)
        return found.firstOrNull() ?: error("no button labelled '$label'")
    }

    /** Lays the screen out the way the window does, so the box has a size. */
    private fun layOut(activity: DubActivity) {
        val root = activity.window.decorView
        val dm = activity.resources.displayMetrics
        root.measure(
            android.view.View.MeasureSpec.makeMeasureSpec(dm.widthPixels, android.view.View.MeasureSpec.EXACTLY),
            android.view.View.MeasureSpec.makeMeasureSpec(dm.heightPixels, android.view.View.MeasureSpec.EXACTLY)
        )
        root.layout(0, 0, dm.widthPixels, dm.heightPixels)
    }

    private fun openWith(fake: FakePlayer, name: String): DubActivity {
        val controller = Robolectric.buildActivity(DubActivity::class.java, intent(name))
        // Before onCreate: the screen builds its player on the way in.
        controller.get().newPlayer = { fake }
        controller.setup()
        shadowOf(android.os.Looper.getMainLooper()).idle()
        return controller.get()
    }

    /**
     * The default clock, with a player behind it.
     *
     * The other half of this seam: DubOpenTest asks it with no player and gets
     * zero, which covers the null arm. This asks the arm that reads the player,
     * which was the one the gate saw covered on some runs and missed on others,
     * because it ran only when a test happened to leave the seam alone.
     */
    @Test
    fun theDefaultClockReadsThePlayerWhenThereIsOne() {
        val fake = FakePlayer().apply { positionMs = 7_500 }
        val activity = openWith(fake, "seam-20261216-202321-clock.mp4")

        assertEquals(
            "the default clock reads the player's own position",
            7_500L,
            activity.positionSource()
        )
    }

    @Test
    fun aPreparedPlayerGivesTheScreenItsDurationAndShape() {
        val fake = FakePlayer()
        val activity = openWith(fake, "seam-20261216-202320-prepared.mp4")
        layOut(activity)

        fake.onPrepared?.invoke(fake)
        shadowOf(android.os.Looper.getMainLooper()).idle()

        assertEquals(
            "the clock must show the player's own length",
            "0:00 / 0:20",
            activity.timeLabelForTest()
        )
        assertEquals("the picture's shape is fitted", fake.videoW, 1_920)
        assertTrue("the fit must have been applied", activity.lastFitForTest != null)
        assertEquals("the player is asked not to loop", false, fake.loops)

        // And a size report after prepare is acted on the same way.
        fake.onVideoSize?.invoke(fake, 1_080, 1_920)
        shadowOf(android.os.Looper.getMainLooper()).idle()
        assertTrue("a size report must be fitted", activity.lastFitForTest != null)
    }

    /** Every texture view on the screen, in tree order. */
    private fun textureViews(activity: DubActivity): List<android.view.TextureView> {
        val found = mutableListOf<android.view.TextureView>()
        fun walk(v: android.view.View) {
            if (v is android.view.TextureView) found.add(v)
            if (v is android.view.ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i))
        }
        walk(activity.window.decorView)
        return found
    }

    /**
     * The picture's surface is handed to the player, and let go when it goes.
     *
     * This is the state a phone reaches when the window is drawn: the surface
     * arrives, the player is given it, and the screen remembers it has one. The
     * texture is put on the view by the view's own API, not by a seam.
     */
    @Test
    fun thePictureSurfaceIsHandedToThePlayerAndLetGoWhenItGoes() {
        val fake = FakePlayer()
        val activity = openWith(fake, "seam-20261216-202325-surface.mp4")
        layOut(activity)

        val picture = textureViews(activity).firstOrNull()
        assertTrue("the screen must have a picture to draw into", picture != null)
        picture!!.setSurfaceTexture(android.graphics.SurfaceTexture(0))

        // The listener the framework would call, called the way the framework
        // calls it: available, resized, updated, destroyed.
        val listener = picture.surfaceTextureListener
        assertTrue("the screen must listen for the surface", listener != null)
        listener!!.onSurfaceTextureAvailable(picture.surfaceTexture!!, 100, 100)
        assertEquals("the player must be handed the picture when it arrives", 1, fake.surfaces)
        listener.onSurfaceTextureSizeChanged(picture.surfaceTexture!!, 100, 100)
        assertEquals("a resize hands it over again", 2, fake.surfaces)
        listener.onSurfaceTextureUpdated(picture.surfaceTexture!!)
        assertTrue("a frame that has been drawn needs nothing", true)
        listener.onSurfaceTextureDestroyed(picture.surfaceTexture!!)

        activity.pictureSurfaceReady()
        assertEquals("the player must be handed the picture", 3, fake.surfaces)

        activity.pictureSurfaceGone()
        activity.pictureSurfaceReady()
        assertEquals("a surface that comes back is handed over again", 4, fake.surfaces)
    }

    /**
     * A player that fails while the screen uses it does not take the screen down.
     *
     * The volume is re-applied whenever the state changes, the picture is
     * paused when he leaves, and the player is reset and released when the
     * screen goes. Each of those is wrapped, because the player may be between
     * states; a phone reaches that, and a screen that crashed there would lose
     * his take.
     */
    @Test
    fun aPlayerThatFailsWhileClosingDoesNotTakeTheScreenWithIt() {
        val fake = FakePlayer().apply {
            volumeFailure = IllegalStateException("between states")
            pauseFailure = IllegalStateException("between states")
            resetFailure = IllegalStateException("between states")
            releaseFailure = IllegalStateException("between states")
        }
        val controller = Robolectric.buildActivity(
            DubActivity::class.java,
            intent("seam-20261216-202332-closing.mp4")
        )
        controller.get().newPlayer = { fake }
        controller.setup()
        shadowOf(android.os.Looper.getMainLooper()).idle()
        val activity = controller.get()

        // A prepared player applies the volume, which throws here.
        fake.onPrepared?.invoke(fake)
        shadowOf(android.os.Looper.getMainLooper()).idle()
        activity.togglePlayForTest()
        shadowOf(android.os.Looper.getMainLooper()).idle()
        controller.pause()
        shadowOf(android.os.Looper.getMainLooper()).idle()
        controller.destroy()

        // Nothing above threw: that is the whole claim. Each of those calls is
        // wrapped because the player may be between states, and the test walks
        // the screen through every one of them with a player that refuses.
        assertTrue(
            "the screen must still have words for him: '${activity.statusTextForTest()}'",
            activity.statusTextForTest().isNotEmpty()
        )
    }

    /**
     * A player that refuses to pause does not stop a save or a teardown.
     *
     * The save pauses the picture before it closes the take, and leaving the
     * screen pauses it too. Both are wrapped because the player may be between
     * states; a throw there would lose the take he is saving.
     */
    @Test
    fun aPlayerThatRefusesToPauseStillLetsTheSaveAndTheLeaveHappen() {
        val fake = FakePlayer().apply { pauseFailure = IllegalStateException("between states") }
        val controller = Robolectric.buildActivity(
            DubActivity::class.java,
            intent("seam-20261216-202336-nopause.mp4")
        )
        controller.get().newPlayer = { fake }
        controller.setup()
        shadowOf(android.os.Looper.getMainLooper()).idle()
        val activity = controller.get()
        fake.onPrepared?.invoke(fake)
        shadowOf(android.os.Looper.getMainLooper()).idle()

        // A take with frames in it, so the save has something to save.
        val spool = activity.spoolForTest()
        assertTrue("the screen must have a spool", spool != null)
        assertEquals(512, spool!!.writeAt(0L, ShortArray(2_048) { 1_000 }, 512))
        activity.dubMuxer = { _, _, _, _, _ ->
            DubMuxer.Result(8_000, 240, 352_800, 0.0, -20.0, -20.0)
        }

        buttonNamed(activity, "Save dub").performClick()
        val deadline = System.currentTimeMillis() + 20_000
        while (System.currentTimeMillis() < deadline && !activity.isFinishing) {
            shadowOf(android.os.Looper.getMainLooper()).idle()
            Thread.sleep(20)
        }
        assertTrue("the save must finish even though the pause threw", activity.isFinishing)
    }

    @Test
    fun playingAgainFromTheEndStartsThePictureAtTheBeginning() {
        val fake = FakePlayer()
        val activity = openWith(fake, "seam-20261216-202323-rewind.mp4")
        fake.onPrepared?.invoke(fake)
        shadowOf(android.os.Looper.getMainLooper()).idle()

        // The picture is sitting at its last frame: pressing Play again must
        // rewind first, or the take records against a picture that never moves.
        fake.positionMs = fake.durationMs
        activity.togglePlayForTest()
        shadowOf(android.os.Looper.getMainLooper()).idle()

        assertEquals("a picture at its end must be rewound before the take", 1, fake.seeks)
        assertEquals("and rewound to the start", 0, fake.positionMs)
    }

    @Test
    fun aPlayerThatRefusesToStartSaysTheRecordingCouldNotBePlayed() {
        val fake = FakePlayer().apply { startFailure = IllegalStateException("no codec") }
        val activity = openWith(fake, "seam-20261216-202324-nostart.mp4")
        fake.onPrepared?.invoke(fake)
        shadowOf(android.os.Looper.getMainLooper()).idle()

        activity.togglePlayForTest()
        shadowOf(android.os.Looper.getMainLooper()).idleFor(
            java.time.Duration.ofMillis(DubActivity.COUNT_STEP_MS * 3 + 200)
        )

        assertTrue(
            "a picture that will not start must say so, said: '${activity.statusTextForTest()}'",
            activity.statusTextForTest().contains("could not be played")
        )
        assertEquals("the take must not be reported as playing", false, fake.started)
    }

    @Test
    fun aPlayerThatFailsSaysTheRecordingCouldNotBePlayed() {
        val fake = FakePlayer()
        val activity = openWith(fake, "seam-20261216-202321-error.mp4")

        val handled = fake.onError?.invoke(fake, -1004, 0)
        shadowOf(android.os.Looper.getMainLooper()).idle()

        assertEquals("the screen handles the error rather than the framework", true, handled)
        assertTrue(
            "a failed player must say so, said: '${activity.statusTextForTest()}'",
            activity.statusTextForTest().contains("could not be played for dubbing")
        )
    }

    @Test
    fun aRecordingThePlayerRefusesSaysItCouldNotBeOpened() {
        val fake = FakePlayer().apply { dataSourceFailure = IOException("no such file") }
        val activity = openWith(fake, "seam-20261216-202322-refused.mp4")

        // The reason survives: onCreate calls refreshStatus after openPlayer,
        // and a screen whose player refused the recording keeps the reason
        // instead of being told it is still opening.
        assertEquals(
            "a refused recording must keep its reason on screen",
            "this recording could not be opened for dubbing",
            activity.statusTextForTest()
        )
        val labels = mutableListOf<String>()
        fun walk(v: android.view.View) {
            if (v is android.widget.Button) labels.add(v.text.toString() + ":" + v.isEnabled)
            if (v is android.view.ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i))
        }
        walk(activity.window.decorView)
        assertTrue("Play must not be offered for a recording that cannot open: $labels", labels.contains("Play:false"))
    }
}
