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
    fun samplesAreWrittenAsTimeAndThreeAxes() {
        addAccelerometer()
        val log = MotionLog(context(), partial(), startNanos = { 1_000_000_000L })
        assertTrue(log.start())

        log.onSensorChanged(event(0f, 0f, 9.81f))
        log.onSensorChanged(event(1f, 2f, 3f))
        assertTrue("a saved log with samples was thrown away", log.stop(save = true))

        val lines = partial().readLines()
        assertEquals(2, lines.size)
        assertTrue("first sample lost its reading: ${lines[0]}", lines[0].endsWith(",0.0,0.0,9.81"))
        assertTrue("second sample lost its reading: ${lines[1]}", lines[1].endsWith(",1.0,2.0,3.0"))
        val first = lines[0].substringBefore(',').toLong()
        val second = lines[1].substringBefore(',').toLong()
        assertTrue("timestamps went backwards: $first then $second", second >= first)
    }

    @Test
    fun aStartTimeThatIsNotKnownFallsBackToNow() {
        addAccelerometer()
        // A zero start (no video track yet) must still produce a usable timestamp
        // rather than a negative one.
        val log = MotionLog(context(), partial(), startNanos = { 0L })
        assertTrue(log.start())
        log.onSensorChanged(event(0f, 0f, 9.81f))
        assertTrue(log.stop(save = true))

        val lines = partial().readLines()
        assertEquals(1, lines.size)
        assertTrue("timestamp was negative: ${lines[0]}", lines[0].substringBefore(',').toLong() >= 0L)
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

    @Test
    fun aSampleThatArrivesAfterTheStopIsIgnored() {
        addAccelerometer()
        val log = MotionLog(context(), partial()) { 1_000_000_000L }
        assertTrue(log.start())
        log.onSensorChanged(event(0f, 0f, 9.81f))
        log.stop(save = true)

        val written = partial().length()
        log.onSensorChanged(event(5f, 5f, 5f))

        assertEquals("a stopped log kept writing", written, partial().length())
    }

    @Test
    fun accuracyChangesAreHarmless() {
        addAccelerometer()
        val log = MotionLog(context(), partial()) { 1_000_000_000L }
        assertTrue(log.start())

        log.onAccuracyChanged(null, 0)
        log.onAccuracyChanged(null, 3)

        // Nothing was asked to be saved, so the stop reports no saved log.
        assertFalse(log.stop(save = false))
        assertFalse(partial().exists())
    }

    @Test
    fun aLogThatCannotBeOpenedDoesNotFailTheTake() {
        // The parent directory is gone, so the CSV cannot be created. A
        // diagnostic sidecar must never fail a recording: the take carries on,
        // the live trace still moves, and the reason is kept rather than
        // swallowed.
        addAccelerometer()
        val unopenable = File(context().cacheDir, "no-such-directory/clip.motion.csv.part")
        val log = MotionLog(context(), unopenable) { 1_000_000_000L }

        assertTrue("the take must start even with no CSV to write", log.start())
        // A jolt well past gravity, so the trace has something to show.
        log.onSensorChanged(event(0f, 0f, 20f))

        assertTrue(
            "the live trace must still be fed, which is what the overlay draws",
            log.trace.energy > 0f
        )
        assertTrue(
            "the reason must be recorded, not swallowed: ${log.csvFailure}",
            log.csvFailure != null
        )
        assertFalse("a take with no CSV saved nothing", log.stop(save = true))
    }

    @Test
    fun stoppingALogThatNeverStartedIsHarmless() {
        // No accelerometer: start() returned before there was a thread, and the
        // stop must not join one that was never made.
        val log = MotionLog(context(), partial()) { 1_000_000_000L }
        assertFalse(log.start())
        assertFalse("a log that never started cannot have saved anything", log.stop(save = true))
    }

    @Test
    fun aTakeWhoseFileWasClearedAwayIsNotSaved() {
        // The cache can be cleared underneath a recording. The samples went to
        // a file that is no longer there, so the stop reports nothing saved and
        // leaves nothing behind rather than claiming a log it cannot produce.
        addAccelerometer()
        val log = MotionLog(context(), partial()) { 1_000_000_000L }
        assertTrue(log.start())
        log.onSensorChanged(event(0f, 0f, 9.81f))
        assertTrue("the sample should have been written", partial().exists())

        assertTrue(partial().delete())
        assertFalse("a file that is gone is not a saved log", log.stop(save = true))
        assertFalse(partial().exists())
    }

    @Test
    fun aWriteThatFailsStopsTheLogInsteadOfCrashing() {
        addAccelerometer()
        val log = MotionLog(context(), partial()) { 1_000_000_000L }
        assertTrue(log.start())

        // The file goes away underneath the writer: the next sample cannot be
        // written, and that must end the log quietly rather than throw into the
        // sensor thread.
        val field = MotionLog::class.java.getDeclaredField("writer")
        field.isAccessible = true
        (field.get(log) as java.io.BufferedWriter?)?.close()
        log.onSensorChanged(event(0f, 0f, 9.81f))

        assertFalse("a failed write left the log running", log.stop(save = true))
    }

    /**
     * A writer whose close fails, as a full cache partition makes it.
     *
     * The failure has to be swallowed: a diagnostic sidecar must never take the
     * take with it. This is also the only way to reach the close inside
     * cleanupFile, which runs while a writer is still open when the sensor
     * refuses to register.
     */
    private fun throwingWriter(): java.io.BufferedWriter =
        object : java.io.BufferedWriter(java.io.StringWriter()) {
            override fun close() {
                throw java.io.IOException("no space left")
            }
            override fun flush() {
                throw java.io.IOException("no space left")
            }
        }

    @Test
    fun aSensorTheFrameworkRefusesLeavesNoFileBehind() {
        addAccelerometer()
        val log = MotionLog(context(), partial()) { 0L }
        log.registerListener = { _, _ -> false }

        assertFalse("a refused registration was reported as started", log.start())
        assertFalse("a refused registration left a partial file", partial().exists())
    }

    @Test
    fun aWriterThatCannotCloseDoesNotBreakTheTake() {
        addAccelerometer()
        val log = MotionLog(context(), partial()) { 0L }
        log.openWriter = { throwingWriter() }
        log.registerListener = { _, _ -> false }

        assertFalse(log.start())
        assertFalse("the failed start left its partial file", partial().exists())
    }

    @Test
    fun aLogFileThatCannotBeDeletedIsSwallowed() {
        addAccelerometer()
        val stuck = object : File(context().cacheDir, "stuck.motion.csv.part") {
            override fun delete(): Boolean = throw SecurityException("not mine to delete")
        }
        val log = MotionLog(context(), stuck) { 0L }

        // The delete before the writer opens is guarded: a sidecar the phone
        // will not let us clear is not a reason to fail the take.
        assertTrue("a file that refuses deletion stopped the take starting", log.start())

        // And the delete cleanupFile tries on the way out is guarded too.
        assertFalse(log.stop(save = false))
    }

    @Test
    fun aSavedFileWithNoBytesInItIsNotReportedAsSaved() {
        addAccelerometer()
        val log = MotionLog(context(), partial()) { 0L }
        // A writer that keeps the bytes in memory: the sample count grows while
        // the file stays empty, which is the case the length check is for.
        log.openWriter = { java.io.BufferedWriter(java.io.StringWriter()) }
        assertTrue(log.start())
        log.onSensorChanged(event(0f, 0f, 9.81f))
        partial().createNewFile()

        assertFalse("an empty file was reported as a saved log", log.stop(save = true))
        assertFalse("the empty log was left behind", partial().exists())
    }

    @Test
    fun theDefaultWriterWritesToTheFileItIsGiven() {
        // The seam's default is the production writer, so this proves the file
        // the log opens is the file the caller named.
        val file = File(context().cacheDir, "motion-default.csv")
        file.delete()
        val log = MotionLog(context(), partial()) { 0L }

        log.openWriter(file).use { writer -> writer.write("t_ms,x,y,z\n0,1,2,3\n") }

        assertEquals("t_ms,x,y,z\n0,1,2,3\n", file.readText())
    }
}
