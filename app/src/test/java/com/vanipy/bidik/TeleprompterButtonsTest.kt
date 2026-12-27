package com.vanipy.bidik

import android.Manifest
import android.app.Application
import android.content.Context
import android.graphics.Canvas
import android.graphics.Rect
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.os.HandlerThread
import android.os.Looper
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.widget.Button
import android.widget.TextView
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
import org.robolectric.annotation.Config
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowCameraCharacteristics
import java.io.File

/**
 * Every button the camera screen builds, pressed as a finger presses it, and
 * the microphone source a clip picks.
 *
 * The other camera tests call the screen's methods directly; these go through
 * the click listeners `buildScreen` attaches, which is the route a press takes
 * and the only one that proves the button is wired to anything.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TeleprompterButtonsTest {

    private class PreviewSurfaceView(ctx: Context, private val real: Surface) : SurfaceView(ctx) {
        private val fake = object : SurfaceHolder {
            override fun getSurface(): Surface = real
            override fun addCallback(cb: SurfaceHolder.Callback) {}
            override fun removeCallback(cb: SurfaceHolder.Callback) {}
            override fun isCreating(): Boolean = false
            override fun setType(t: Int) {}
            override fun setFixedSize(w: Int, h: Int) {}
            override fun setSizeFromLayout() {}
            override fun setFormat(f: Int) {}
            override fun setKeepScreenOn(b: Boolean) {}
            override fun lockCanvas(): Canvas = throw UnsupportedOperationException()
            override fun lockCanvas(dirty: Rect?): Canvas = throw UnsupportedOperationException()
            override fun unlockCanvasAndPost(c: Canvas) {}
            override fun getSurfaceFrame(): Rect = Rect(0, 0, 720, 1280)
        }

        override fun getHolder(): SurfaceHolder = fake
    }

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

    private fun status(activity: TeleprompterActivity): String =
        field<TextView>(activity, "statusLine").text.toString()

    private fun idle(activity: TeleprompterActivity) {
        shadowOf(Looper.getMainLooper()).idle()
        field<HandlerThread?>(activity, "cameraThread")?.let { shadowOf(it.looper).idle() }
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun registerCamera() {
        val manager = app().getSystemService(Context.CAMERA_SERVICE) as CameraManager
        val chars = ShadowCameraCharacteristics.newCameraCharacteristics()
        val shadowChars = Shadow.extract<ShadowCameraCharacteristics>(chars)
        shadowChars.set(CameraCharacteristics.SENSOR_ORIENTATION, 90)
        shadowChars.set(CameraCharacteristics.LENS_FACING, CameraCharacteristics.LENS_FACING_FRONT)
        shadowOf(manager).addCamera("0", chars)
    }

    private fun screen(vararg granted: String): TeleprompterActivity {
        shadowOf(app()).grantPermissions(*granted)
        registerCamera()
        val activity = Robolectric.buildActivity(TeleprompterActivity::class.java).setup().get()
        setField(activity, "previewView", PreviewSurfaceView(activity, Surface(SurfaceTexture(0))))
        return activity
    }

    private fun button(activity: TeleprompterActivity, name: String): Button =
        field<Button>(activity, name)

    @Test
    fun theRecordButtonStartsTheCountdown() {
        val activity = screen(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)

        button(activity, "startBtn").performClick()

        assertTrue("the record button started nothing", activity.countingNow())
    }

    @Test
    fun theStopButtonEndsAClipThatIsRunning() {
        val activity = screen(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)
        setField(activity, "recording", true)
        setField(activity, "recorder", null)
        setField(activity, "output", null)

        button(activity, "stopBtn").performClick()

        assertFalse("the stop button left the clip running", field<Boolean>(activity, "recording"))
    }

    @Test
    fun theBackButtonClosesTheScreen() {
        val activity = screen(Manifest.permission.CAMERA)

        button(activity, "leftBtn") // the arrow is the first cell of the row
        val back = firstButtonLabelled(activity, "\u2190")

        back.performClick()

        assertTrue("the back arrow did not close the screen", activity.isFinishing)
    }

    /** The back arrow has no field of its own; it is found by its label. */
    private fun firstButtonLabelled(activity: TeleprompterActivity, label: String): Button {
        fun find(v: View): Button? {
            if (v is Button && v.text.toString() == label) return v
            if (v is android.view.ViewGroup) {
                for (i in 0 until v.childCount) {
                    val found = find(v.getChildAt(i))
                    if (found != null) return found
                }
            }
            return null
        }
        return find(activity.window.decorView) ?: error("no button labelled $label")
    }

    @Test
    fun theFormatButtonSwitchesTheShape() {
        val activity = screen(Manifest.permission.CAMERA)
        val before = field<Boolean>(activity, "formatHorizontal")

        button(activity, "formatBtn").performClick()

        assertNotEquals("the format button changed nothing",
            before, field<Boolean>(activity, "formatHorizontal"))
        assertEquals(
            if (field<Boolean>(activity, "formatHorizontal")) "16:9" else "9:16",
            button(activity, "formatBtn").text.toString()
        )
    }

    @Test
    fun theScriptButtonTurnsEditingOn() {
        val activity = screen(Manifest.permission.CAMERA)
        val before = field<Boolean>(activity, "editing")

        button(activity, "editBtn").performClick()

        assertNotEquals("the script button did not change the mode",
            before, field<Boolean>(activity, "editing"))
        assertEquals(
            "the label does not say what the button will do next",
            if (field<Boolean>(activity, "editing")) "Done" else "Script",
            button(activity, "editBtn").text.toString()
        )
    }

    @Test
    fun theHideButtonHidesTheControls() {
        val activity = screen(Manifest.permission.CAMERA)

        button(activity, "hideBtn").performClick()

        assertTrue("the hide button left the controls up", field<Boolean>(activity, "controlsHidden"))
        assertEquals(View.GONE, field<View>(activity, "panel").visibility)
    }

    @Test
    fun theWidthButtonCyclesTheWidth() {
        val activity = screen(Manifest.permission.CAMERA)
        val before = field<Int>(activity, "widthPercent")

        button(activity, "widthBtn").performClick()

        assertNotEquals("the width button changed nothing",
            before, field<Int>(activity, "widthPercent"))
        assertEquals(
            "W" + field<Int>(activity, "widthPercent"),
            button(activity, "widthBtn").text.toString()
        )
    }

    @Test
    fun theLeftButtonSnapsTheBlockBackToTheEdge() {
        val activity = screen(Manifest.permission.CAMERA)
        setField(activity, "overlayOffsetX", 240)

        button(activity, "leftBtn").performClick()

        assertEquals(0, field<Int>(activity, "overlayOffsetX"))
    }

    @Test
    fun theSizeButtonsStepTheTextBothWays() {
        val activity = screen(Manifest.permission.CAMERA)
        val before = field<Float>(activity, "textSizeSp")

        val bigger = firstButtonLabelled(activity, "A+")
        bigger.performClick()
        val grown = field<Float>(activity, "textSizeSp")
        assertNotEquals("A+ changed nothing", before, grown)

        val smaller = firstButtonLabelled(activity, "A-")
        smaller.performClick()
        assertEquals("A- did not take the step back", before, field<Float>(activity, "textSizeSp"))
    }

    @Test
    fun theMicTestButtonAsksForTheMicrophoneWhenItIsNotAllowed() {
        val activity = screen(Manifest.permission.CAMERA)

        button(activity, "micTestBtn").performClick()

        assertFalse("the screen thinks it has a microphone it was refused",
            activity.micGrantedNow())
        assertEquals("the test meter was shown without a microphone",
            View.GONE, field<View>(activity, "micMeter").visibility)
    }

    /** A working microphone is kept, and the other source is never measured. */
    @Test
    fun aClipKeepsAMicrophoneThatAnswers() {
        val activity = screen(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)
        open(activity)
        val measured = ArrayList<Int>()
        activity.measureMic = { source, _, _ ->
            measured.add(source)
            900
        }

        startRecording(activity)

        idle(activity)
        assertEquals(listOf(android.media.MediaRecorder.AudioSource.MIC), measured)
        assertTrue("the clip did not start", field<Boolean>(activity, "recording"))
    }

    /** A silent microphone hands the clip to the camcorder source. */
    @Test
    fun aSilentMicrophoneHandsTheClipToTheCamcorder() {
        val activity = screen(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)
        open(activity)
        val measured = ArrayList<Int>()
        activity.measureMic = { source, _, _ ->
            measured.add(source)
            if (source == android.media.MediaRecorder.AudioSource.CAMCORDER) 900 else -1
        }

        startRecording(activity)

        assertEquals(
            listOf(
                android.media.MediaRecorder.AudioSource.MIC,
                android.media.MediaRecorder.AudioSource.CAMCORDER
            ),
            measured
        )
        assertFalse(
            "the screen warned about silence although the camcorder answered: ${status(activity)}",
            status(activity).contains("delivering silence")
        )
    }

    /** Both silent: the clip says so instead of shipping a silent take quietly. */
    @Test
    fun aClipSaysSoWhenBothSourcesAreSilent() {
        val activity = screen(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)
        open(activity)
        activity.measureMic = { _, _, _ -> -1 }

        startRecording(activity)

        assertTrue(
            "the screen did not say the microphone was silent: ${status(activity)}",
            status(activity).contains("delivering silence")
        )
        idle(activity)
    }

    private fun open(activity: TeleprompterActivity) {
        val m = TeleprompterActivity::class.java.getDeclaredMethod("openCamera")
        m.isAccessible = true
        m.invoke(activity)
        idle(activity)
    }

    private fun startRecording(activity: TeleprompterActivity) {
        val m = TeleprompterActivity::class.java.getDeclaredMethod("startRecording")
        m.isAccessible = true
        m.invoke(activity)
    }

    @Test
    fun theFormatButtonTogglesBothWays() {
        val activity = screen(Manifest.permission.CAMERA)
        val start = field<Boolean>(activity, "formatHorizontal")

        button(activity, "formatBtn").performClick()
        assertEquals("the first tap did not change the layout",
            !start, field<Boolean>(activity, "formatHorizontal"))

        button(activity, "formatBtn").performClick()
        assertEquals("the second tap did not change it back",
            start, field<Boolean>(activity, "formatHorizontal"))
    }

    @Test
    fun theScriptButtonTogglesBothWays() {
        val activity = screen(Manifest.permission.CAMERA)
        val start = field<Boolean>(activity, "editing")

        button(activity, "editBtn").performClick()
        assertEquals("the first tap did not change the mode",
            !start, field<Boolean>(activity, "editing"))

        button(activity, "editBtn").performClick()
        assertEquals("the second tap did not change it back",
            start, field<Boolean>(activity, "editing"))
    }
}
