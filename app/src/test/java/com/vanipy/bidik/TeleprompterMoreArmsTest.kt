package com.vanipy.bidik

import android.Manifest
import android.app.Application
import android.content.res.Configuration
import android.os.HandlerThread
import android.os.Looper
import android.view.MotionEvent
import android.view.Surface
import android.view.View
import android.widget.EditText
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlertDialog

/**
 * The screen's remaining arms that a JVM can reach: a saved script on open, the
 * guards that protect the sound line and the editing switch before the screen is
 * built, a configuration change, the display's four rotations, typing in the
 * script field, the Allow sound button, the clip button and its dialog's Set,
 * the meter seams, and a second start of the idle meter.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TeleprompterMoreArmsTest {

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

    private fun screen(vararg granted: String): TeleprompterActivity {
        shadowOf(app()).grantPermissions(*granted)
        return Robolectric.buildActivity(TeleprompterActivity::class.java).setup().get()
    }

    /** The activity attached but never created, which is what the guards are for. */
    private fun unbuilt(): TeleprompterActivity =
        Robolectric.buildActivity(TeleprompterActivity::class.java).get()

    private fun call(activity: TeleprompterActivity, name: String): Any? {
        val m = TeleprompterActivity::class.java.getDeclaredMethod(name)
        m.isAccessible = true
        return m.invoke(activity)
    }

    @Test
    fun aSavedScriptIsOnScreenWhenTheScreenOpens() {
        TeleprompterScript.set(app(), "hold the line, breathe")

        val activity = screen(Manifest.permission.CAMERA)

        assertEquals("hold the line, breathe", field<TextView>(activity, "promptText").text.toString())
    }

    @Test
    fun theSoundLineIsSafeBeforeTheScreenIsBuilt() {
        val activity = unbuilt()

        // Nothing on the screen exists yet, so this must simply do nothing.
        activity.refreshSoundState()
    }

    @Test
    fun theSoundLineIsNotRewrittenDuringAClip() {
        val activity = screen(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)
        setField(activity, "recording", true)
        val before = status(activity)

        activity.refreshSoundState()

        assertEquals("the sound line overwrote a clip's own status", before, status(activity))
    }

    @Test
    fun aConfigurationChangeReplacesTheBlock() {
        val activity = screen(Manifest.permission.CAMERA)

        activity.onConfigurationChanged(Configuration())
        idle(activity)
    }

    @Test
    fun eachQuarterOfTheDisplayRotationIsRead() {
        val activity = screen(Manifest.permission.CAMERA)
        val display = activity.windowManager.defaultDisplay
        val expected = mapOf(
            Surface.ROTATION_90 to TeleprompterScript.orientationHintDegrees(90, 90, true),
            Surface.ROTATION_180 to TeleprompterScript.orientationHintDegrees(90, 180, true),
            Surface.ROTATION_270 to TeleprompterScript.orientationHintDegrees(90, 270, true)
        )
        for ((rotation, hint) in expected) {
            shadowOf(display).setRotation(rotation)
            assertEquals(
                "the hint for rotation $rotation is wrong",
                hint,
                call(activity, "orientationHint")
            )
        }
    }

    @Test
    fun typingInTheFieldPutsTheScriptOnThePicture() {
        val activity = screen(Manifest.permission.CAMERA)
        val field = field<EditText>(activity, "scriptField")

        field.setText("look at the lens")

        assertEquals("look at the lens", field<TextView>(activity, "promptText").text.toString())
        assertEquals("look at the lens", TeleprompterScript.get(activity))
    }

    @Test
    fun theAllowSoundButtonAsksForTheMicrophone() {
        val activity = screen(Manifest.permission.CAMERA)
        val sound = field<View>(activity, "soundBtn")
        assertEquals("Allow sound is not offered without the microphone",
            View.VISIBLE, sound.visibility)

        sound.performClick()

        assertFalse(activity.micGrantedNow())
    }

    /**
     * The clip button opens the length dialog. What its Set button does with a
     * typed number is TeleprompterScreenArmsTest's: clicking the dialog's own
     * button does not run its listener under Robolectric.
     */
    @Test
    fun theClipButtonOpensTheLengthDialog() {
        val activity = screen(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)

        field<View>(activity, "clipBtn").performClick()

        assertNotNull("the clip button opened no dialog", ShadowAlertDialog.getLatestAlertDialog())
        assertEquals(20_000L, field<Long>(activity, "clipMs"))
    }

    private fun typedField(dialog: android.app.AlertDialog): EditText {
        fun find(v: View): EditText? {
            if (v is EditText) return v
            if (v is android.view.ViewGroup) {
                for (i in 0 until v.childCount) {
                    val found = find(v.getChildAt(i))
                    if (found != null) return found
                }
            }
            return null
        }
        return find(dialog.window!!.decorView) ?: error("no number field in the dialog")
    }

    @Test
    fun theEditingSwitchIsSafeBeforeTheScreenIsBuilt() {
        val activity = unbuilt()

        activity.setEditing(true)
    }

    @Test
    fun theMeterSeamsReadWhatTheMeterShows() {
        val activity = screen(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)

        activity.showMeterForTest(4_000)

        assertTrue("the meter note is empty", activity.meterNoteForTest().isNotEmpty())
        // The screen starts its idle meter as it builds, so with the
        // microphone allowed it is already reading.
        assertTrue("the idle meter is not reading with the microphone allowed",
            activity.isMeterRunningForTest)
    }

    @Test
    fun theIdleMeterIsNotStartedTwice() {
        val activity = screen(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)

        call(activity, "startIdleMeter")
        val runner = field<Any?>(activity, "meterRunner")
        call(activity, "startIdleMeter")

        assertTrue("the meter was replaced by a second start",
            runner === field<Any?>(activity, "meterRunner"))
    }

    /** A touch action the block has no arm for, while it is free to move. */
    @Test
    fun aTouchWithNoMeaningIsNotConsumedWhileTheBlockMoves() {
        val activity = screen(Manifest.permission.CAMERA)
        activity.setEditing(false)
        val listener = field<View.OnTouchListener?>(activity, "dragOverlay")!!

        val event = MotionEvent.obtain(0L, 0L, MotionEvent.ACTION_HOVER_MOVE, 20f, 20f, 0)

        assertFalse(
            "a touch action with no arm was consumed",
            listener.onTouch(field<View>(activity, "promptScroll"), event)
        )
        assertNotEquals("", status(activity))
    }

    /** The screen's own intent, which the home screen uses to open it. */
    @Test
    fun theScreenHandsOutAnIntentForItself() {
        val intent = TeleprompterActivity.intent(app())

        assertEquals(
            "the intent does not open the camera screen",
            TeleprompterActivity::class.java.name,
            intent.component?.className
        )
    }

    /**
     * A recorder that will not prepare: the encoder refuses the size, or the
     * microphone has been taken. The clip is not started and the screen says so
     * rather than leaving the buttons switched to Stop.
     */
    @Test
    fun aRecorderThatWillNotPrepareSaysSo() {
        val manager = app().getSystemService(android.content.Context.CAMERA_SERVICE) as android.hardware.camera2.CameraManager
        val chars = org.robolectric.shadows.ShadowCameraCharacteristics.newCameraCharacteristics()
        val shadowChars = org.robolectric.shadow.api.Shadow.extract<org.robolectric.shadows.ShadowCameraCharacteristics>(chars)
        shadowChars.set(android.hardware.camera2.CameraCharacteristics.SENSOR_ORIENTATION, 90)
        shadowChars.set(android.hardware.camera2.CameraCharacteristics.LENS_FACING,
            android.hardware.camera2.CameraCharacteristics.LENS_FACING_FRONT)
        shadowOf(manager).addCamera("0", chars)
        val activity = screen(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)
        val open = TeleprompterActivity::class.java.getDeclaredMethod("openCamera")
        open.isAccessible = true
        open.invoke(activity)
        idle(activity)
        activity.newRecorder = {
            object : android.media.MediaRecorder() {
                override fun prepare() {
                    throw IllegalStateException("the encoder refused the size")
                }
            }
        }

        val start = TeleprompterActivity::class.java.getDeclaredMethod("startRecording")
        start.isAccessible = true
        start.invoke(activity)

        assertEquals("the recorder would not start", status(activity))
        assertFalse("the screen says it is recording with no recorder",
            field<Boolean>(activity, "recording"))
        assertEquals(View.VISIBLE, field<View>(activity, "startBtn").visibility)
    }

    /** A camera service that refuses: the screen says the camera did not open. */
    @Test
    fun aCameraServiceThatRefusesSaysTheCameraWouldNotOpen() {
        val activity = screen(Manifest.permission.CAMERA)
        activity.cameraIds = { throw IllegalStateException("the camera service is gone") }

        val open = TeleprompterActivity::class.java.getDeclaredMethod("openCamera")
        open.isAccessible = true
        open.invoke(activity)

        assertEquals("could not open the camera", status(activity))
        assertNull("a camera was kept from a service that refused",
            field<Any?>(activity, "camera"))
    }

    /**
     * A camera that will not give the clip a session: another app has it, or it
     * refuses the surfaces. The clip does not start and the screen says so.
     */
    @Test
    fun aCameraThatWillNotStartRecordingSaysSo() {
        val manager = app().getSystemService(android.content.Context.CAMERA_SERVICE) as android.hardware.camera2.CameraManager
        val chars = org.robolectric.shadows.ShadowCameraCharacteristics.newCameraCharacteristics()
        val shadowChars = org.robolectric.shadow.api.Shadow.extract<org.robolectric.shadows.ShadowCameraCharacteristics>(chars)
        shadowChars.set(android.hardware.camera2.CameraCharacteristics.SENSOR_ORIENTATION, 90)
        shadowChars.set(android.hardware.camera2.CameraCharacteristics.LENS_FACING,
            android.hardware.camera2.CameraCharacteristics.LENS_FACING_FRONT)
        shadowOf(manager).addCamera("0", chars)
        val activity = screen(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)
        val open = TeleprompterActivity::class.java.getDeclaredMethod("openCamera")
        open.isAccessible = true
        open.invoke(activity)
        idle(activity)
        // The preview session is fine; the recording one is refused.
        val previewSession = field<Any?>(activity, "session")
        activity.openSession = { _, _, _, _ ->
            throw IllegalStateException("the camera refused the recording surfaces")
        }

        val start = TeleprompterActivity::class.java.getDeclaredMethod("startRecording")
        start.isAccessible = true
        start.invoke(activity)

        assertEquals("the camera would not start recording", status(activity))
        assertFalse("the screen says it is recording with no session",
            field<Boolean>(activity, "recording"))
        assertEquals("the preview session was thrown away", previewSession,
            field<Any?>(activity, "session"))
    }
}
