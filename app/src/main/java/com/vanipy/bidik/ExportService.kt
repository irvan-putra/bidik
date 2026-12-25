package com.vanipy.bidik

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.app.ServiceCompat

/**
 * Foreground service (type dataSync) that keeps the process alive and
 * un-throttled while an MP4/GIF export runs, so switching to another
 * app no longer gets Bidik killed (0.1.14/0.1.15 were killed in the
 * background by Android). The export itself still runs in the app's
 * own coroutine; this service only holds the process foreground and
 * shows live progress in the notification. While it is active the
 * [ForegroundGate] lets decoding continue in the background; if the
 * service cannot start, decoding falls back to pausing in the
 * background, as in 0.1.16.
 */
class ExportService : Service() {
    private val handler = Handler(Looper.getMainLooper())
    private val tick = object : Runnable {
        override fun run() {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.notify(NOTIFICATION_ID, build())
            handler.postDelayed(this, 1000L)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Export", NotificationManager.IMPORTANCE_LOW)
        )
        try {
            startForegroundWith(
                this, NOTIFICATION_ID, build(), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } catch (e: Exception) {
            // Could not become foreground: decoding pauses in the
            // background instead (the ForegroundGate fallback).
            keepAlive = false
            DiagLog.log(this, "export", "service_failed",
                detail = "category=${DiagLog.errorCategory(e)}")
            stopSelf()
            return START_NOT_STICKY
        }
        handler.removeCallbacks(tick)
        handler.postDelayed(tick, 1000L)
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        handler.removeCallbacks(tick)
        super.onDestroy()
    }

    private fun build(): Notification {
        val s = progress?.snapshot()
        val text = if (s == null) "working" else buildString {
            if (s.percent >= 0) append("${s.percent}%  ")
            append(s.stage)
            if (s.frames.isNotEmpty()) append("  ·  ${s.frames}")
            if (s.eta.isNotEmpty()) append("  ·  ${s.eta}")
        }
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("bidik is exporting")
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .apply {
                val pct = s?.percent ?: -1
                setProgress(100, pct.coerceAtLeast(0), pct < 0)
            }
            .build()
    }

    companion object {
        const val NOTIFICATION_ID = 4322
        private const val CHANNEL_ID = "export"

        // @JvmField for the same reason as ForegroundGate.foreground: the
        // getter had no caller, because reads in this module go straight to
        // the field. Nothing reflects over it; tests write it and build()
        // reads it.
        @JvmField
        @Volatile
        internal var progress: ExportProgress? = null

        /** True while the service is (about to be) holding the process foreground. */
        @Volatile internal var keepAlive: Boolean = false

        /**
         * How the service becomes foreground.
         *
         * A seam: a phone can refuse it, and the fallback below - decoding
         * pauses in the background instead - is a state worth holding the
         * service to rather than a catch nobody has ever executed.
         */
        internal var startForegroundWith: (Service, Int, Notification, Int) -> Unit =
            { service, id, notification, type ->
                ServiceCompat.startForeground(service, id, notification, type)
            }

        /** Starts the foreground service for one export. Safe to call twice. */
        fun begin(context: Context, p: ExportProgress) {
            progress = p
            keepAlive = true
            try {
                context.startForegroundService(Intent(context, ExportService::class.java))
            } catch (e: Exception) {
                keepAlive = false
                DiagLog.log(context, "export", "service_failed",
                    detail = "category=${DiagLog.errorCategory(e)}")
            }
        }

        fun end(context: Context) {
            keepAlive = false
            progress = null
            context.stopService(Intent(context, ExportService::class.java))
        }
    }
}
