package com.vanipy.bidik

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorManager
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadow.api.Shadow
import java.io.File

/**
 * MotionLog: the accelerometer sidecar written next to a recording. The CSV
 * is the part worth checking - timestamps relative to the video's first
 * frame, and the rule that a recording which is not saved leaves no file
 * behind. The sensor itself is Robolectric's stand-in.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MotionLogTest {

    private fun context(): Context = ApplicationProvider.getApplicationContext()

    private fun partial(): File = File(context().cacheDir, "clip.motion.csv.part")

    private fun addAccelerometer() {
        val manager = context().getSystemService(Context.SENSOR_SERVICE) as SensorManager
        shadowOf(manager).addSensor(sensor(Sensor.TYPE_ACCELEROMETER))
    }

    /** A Sensor of the given type; the type field is private, so it is set directly. */
    private fun sensor(type: Int): Sensor {
        val sensor = Shadow.newInstanceOf(Sensor::class.java)
        val field = Sensor::class.java.getDeclaredField("mType")
        field.isAccessible = true
        field.setInt(sensor, type)
        return sensor
    }

    /** A SensorEvent carrying the given reading, without the hidden constructor. */
    private fun event(x: Float, y: Float, z: Float): SensorEvent {
        val event = Shadow.newInstanceOf(SensorEvent::class.java)
        val values = FloatArray(3)
        values[0] = x
        values[1] = y
        values[2] = z
        val field = SensorEvent::class.java.getDeclaredField("values")
        field.isAccessible = true
        field.set(event, values)
        return event
    }

    @Test
    fun aPhoneWithNoAccelerometerStartsNothing() {
        val log = MotionLog(context(), partial()) { 0L }
        assertFalse(log.start())
        assertFalse("a refused start left a file behind", partial().exists())
    }

    @Test
    fun samplesAreWrittenRelativeToTheFirstFrame() {
        addAccelerometer()
        var now = 1_000_000_000L
        val log = MotionLog(context(), partial(), startNanos = { now })
        assertTrue(log.start())

        log.onSensorChanged(event(0f, 0f, 9.81f))
        now += 500_000_000L
        log.onSensorChanged(event(1f, 2f, 3f))
        assertTrue("a saved log with samples was thrown away", log.stop(save = true))

        val lines = partial().readLines()
        assertEquals(2, lines.size)
        assertTrue(lines[0].startsWith("0,"))
        assertTrue("second sample was not half a second later: ${lines[1]}", lines[1].startsWith("500,"))
        assertTrue(lines[1].contains("1.0,2.0,3.0"))
    }

    @Test
    fun anUnsavedRecordingLeavesNoLog() {
        addAccelerometer()
        val log = MotionLog(context(), partial()) { 0L }
        assertTrue(log.start())
        log.onSensorChanged(event(0f, 0f, 9.81f))

        assertFalse(log.stop(save = false))
        assertFalse("an unsaved recording left its log", partial().exists())
    }

    @Test
    fun aRecordingWithNoSamplesIsNotSaved() {
        addAccelerometer()
        val log = MotionLog(context(), partial()) { 0L }
        assertTrue(log.start())

        assertFalse("an empty log was reported as saved", log.stop(save = true))
        assertFalse(partial().exists())
    }

    @Test
    fun theShakeModelIsFedWithoutACsv() {
        addAccelerometer()
        val log = MotionLog(context(), partial(), writeCsv = false) { 0L }
        assertTrue(log.start())
        log.onSensorChanged(event(0f, 0f, 9.81f))

        // No CSV was asked for, so nothing is saved even when asked to save.
        assertFalse(log.stop(save = true))
        assertFalse("writeCsv=false still wrote a file", partial().exists())
    }
}
