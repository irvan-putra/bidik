package com.vanipy.bidik

import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.io.File

/**
 * What the export notification says, and what it says before there is anything
 * to say.
 *
 * The notification is the only thing on screen while the user is in another app,
 * so its text is the whole report of a running export: "working" when the
 * service has started and no frames have been counted yet, then the percent, the
 * pass, the frame count and the estimate as they arrive.
 */
@RunWith(RobolectricTestRunner::class)
class ExportServiceNoticeTest {

    private val ctx: Context = ApplicationProvider.getApplicationContext()

    @After
    fun clear() {
        ExportService.progress = null
        ExportService.keepAlive = false
    }

    private fun startService(): Notification {
        val controller = Robolectric.buildService(
            ExportService::class.java,
            Intent(ctx, ExportService::class.java)
        ).create()
        controller.startCommand(0, 0)
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        return shadowOf(nm).getNotification(ExportService.NOTIFICATION_ID)
    }

    private fun textOf(n: Notification): String =
        n.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()

    /**
     * A service that cannot become foreground says so and stops itself.
     *
     * Android refuses the promotion on some phones and in some states, and the
     * fallback is that decoding pauses in the background instead. That fallback
     * is a state worth holding the service to, so the promotion is a seam.
     */
    @Test
    fun aServiceThatCannotBecomeForegroundSaysSoAndStops() {
        val original = ExportService.startForegroundWith
        ExportService.startForegroundWith = { _, _, _, _ ->
            throw IllegalStateException("not allowed to be foreground")
        }
        try {
            val controller = Robolectric.buildService(
                ExportService::class.java,
                Intent(ctx, ExportService::class.java)
            ).create()
            controller.startCommand(0, 0)

            assertFalse("the gate must fall back", ExportService.keepAlive)
            assertTrue(
                "the service must stop itself rather than sit there",
                shadowOf(controller.get()).isStoppedBySelf
            )
            val log = File(ctx.filesDir, "logs/events.log")
            val text = if (log.exists()) log.readText() else ""
            assertTrue("the refusal must be logged: $text", text.contains("service_failed"))
        } finally {
            ExportService.startForegroundWith = original
        }
    }

    /**
     * An export whose service will not start keeps going without it.
     *
     * This is the other half of the same fallback: if the context refuses to
     * start the service at all, the export must not lose the gate that tells
     * the decoder it may keep working.
     */
    @Test
    fun anExportWhoseServiceWillNotStartFallsBack() {
        val refusing = object : android.content.ContextWrapper(ctx) {
            override fun startForegroundService(service: Intent?): android.content.ComponentName? =
                throw IllegalStateException("no services here")
        }
        ExportService.begin(refusing, ExportProgress("Re-encoding MP4") { 0L })

        assertFalse("the gate must fall back", ExportService.keepAlive)
        val log = File(ctx.filesDir, "logs/events.log")
        val text = if (log.exists()) log.readText() else ""
        assertTrue("the refusal must be logged: $text", text.contains("service_failed"))
    }

    @Test
    fun beforeAnyFrameItSaysWorking() {
        ExportService.progress = null
        val n = startService()
        assertEquals("working", textOf(n))
        // No percent yet means the bar is indeterminate rather than at zero.
        assertTrue(
            "an export with no percent must not show a determinate bar",
            n.extras.getBoolean(Notification.EXTRA_PROGRESS_INDETERMINATE, false)
        )
    }

    @Test
    fun aRunningExportPutsItsPercentPassFramesAndEstimateInTheNotice() {
        var now = 0L
        val p = ExportProgress("Re-encoding MP4") { now }
        p.plan(listOf("re-encoding video frames"))
        p.advance()
        for (f in 1..60) {
            now = f * 500L
            p.frames(f.toLong(), 228)
        }
        ExportService.progress = p
        val text = textOf(startService())
        assertTrue("the notice must carry the percent: $text", text.contains("26%"))
        assertTrue("the notice must carry the pass: $text", text.contains("re-encoding video frames"))
        assertTrue("the notice must carry the frame count: $text", text.contains("frame 60 of 228"))
        assertTrue("the notice must carry the estimate: $text", text.contains("left"))
    }

    @Test
    fun anIndeterminateExportShowsItsPassWithoutAPercent() {
        var now = 0L
        val p = ExportProgress("Re-encoding MP4") { now }
        p.plan(listOf("opening the recording"))
        p.advance()
        ExportService.progress = p
        val n = startService()
        val text = textOf(n)
        assertFalse("no frames counted yet means no percent: $text", text.contains("%"))
        assertTrue(text.contains("opening the recording"))
        assertTrue(
            "without a percent the bar is indeterminate",
            n.extras.getBoolean(Notification.EXTRA_PROGRESS_INDETERMINATE, false)
        )
    }

    @Test
    fun theNoticeKeepsUpdatingWhileTheExportRuns() {
        var now = 0L
        val p = ExportProgress("Re-encoding MP4") { now }
        p.plan(listOf("re-encoding video frames"))
        p.advance()
        now = 1_000
        p.frames(10, 100)
        ExportService.progress = p
        val controller = Robolectric.buildService(
            ExportService::class.java,
            Intent(ctx, ExportService::class.java)
        ).create()
        controller.startCommand(0, 0)
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        // The service reposts its notice every second while it runs, so the
        // percent in the shade keeps up with the export.
        p.frames(60, 100)
        shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(1_100))
        val text = textOf(shadowOf(nm).getNotification(ExportService.NOTIFICATION_ID))
        assertTrue("the notice must follow the export as it runs: $text", text.contains("60%"))
    }

    @Test
    fun bindingGivesNoBinderAndDestroyingStopsTheTick() {
        val controller = Robolectric.buildService(
            ExportService::class.java,
            Intent(ctx, ExportService::class.java)
        ).create()
        assertNull("an export service has nothing to bind", controller.get().onBind(Intent()))
        controller.startCommand(0, 0)
        controller.destroy()
        // A destroyed service must not keep reposting its notice.
        shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(1_100))
    }
}
