package com.vanipy.bidik

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.text.ParsePosition
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * On-device diagnostics log.
 *
 * Purpose: when a run misbehaves on the phone, the log must say which
 * step failed, when, and how long it took - without storing page or
 * account content. Call sites pass stage names, timings, counters and
 * bounded error categories; arbitrary detail text is omitted.
 *
 * Storage: filesDir/logs/events.log (JSON lines). When it grows past the
 * cap it rotates to events-prev.log, so one older generation is kept
 * rather than deleted outright. Both files leave the phone only when the
 * user exports them from the diagnostics view.
 */
object DiagLog {
    private const val MAX_BYTES = 512L * 1024L

    private val iso = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSSXXX", Locale.US)

    private fun dir(context: Context) = File(context.filesDir, "logs")
    private fun current(context: Context) = File(dir(context), "events.log")
    private fun previous(context: Context) = File(dir(context), "events-prev.log")

    /**
     * The sentences [CaptureDiagnosis] can write. Fixed text, so they are
     * allowed by value rather than by pattern - and a new sentence has to
     * be added here or the export drops it, which is the failure that lost
     * the 0.1.37 measurements.
     */
    private val VERDICTS = setOf(
        "the microphone answers with no player and goes quiet with one open",
        "the microphone answers only while a player is open",
        "the microphone answers with a player open and with none",
        "the microphone is quiet both ways while the camcorder source answers",
        "the microphone is quiet with a player open and with none",
        // AudioRoute verdicts.
        "the system says the microphone is muted",
        "the phone is recording through a bluetooth headset",
        "the phone is recording through a wired headset",
        "the phone is recording through a usb microphone",
        "the recorder is not on the built-in microphone",
        "the system offers no input device",
        "the recorder is on the built-in microphone",
        // MicDeviceProbe verdicts.
        "no microphone source could be opened",
        "every microphone source refused to open",
        "every microphone source read digital silence",
        "the sources carried room tone, not a voice",
        "the default source carried a voice",
        "the mic source carried a voice",
        "the camcorder source carried a voice",
        "the voice_recognition source carried a voice",
        "the voice_communication source carried a voice",
        "the unprocessed source carried a voice",
        // MicDeviceProbe spoken-measurement verdicts.
        "the microphone is digitally silent",
        "the microphone hears the room but not a voice",
        "the microphone hears a voice, only barely above the room",
        "the microphone hears a voice"
    )

    /** Keep only small, known-safe detail shapes. Never pass free-form text. */
    internal fun sanitize(detail: String): String {
        val category = "(?:dns_resolution_failed|private_address_blocked|cgnat_address_blocked|ula_address_blocked|page_load_failed_or_timed_out|invalid_url_host|network_timeout|io_error|out_of_memory|operation_failed)"
        val allowed = listOf(
            Regex("category=$category"),
            Regex("page_index=\\d+(?: of \\d+)?(?: category=$category)?"),
            Regex("pages=\\d+"),
            Regex("stage=(?:queue|capture)"),
            Regex("ok=\\d+ failed=\\d+"),
            Regex("code=-?\\d+"),
            Regex("t=\\d+(?: category=$category)?"),
            Regex("delay=\\d+ autostop=\\d+ bars=(?:shown|hidden)"),
            Regex("delay=\\d+ autostop=\\d+ bars=(?:shown|hidden) sound=(?:on|off|unavailable) motion=(?:true|false) dot=(?:true|false) shake=(?:true|false)"),
            Regex("frames=\\d+"),
            Regex("level=\\d+ foreground=(?:true|false)"),
            Regex("frame=\\d+ of \\d+ heap=\\d+ of \\d+"),
            Regex("exit=[a-z_]+ importance=\\d+"),
            Regex("frame=\\d+ of \\d+"),
            Regex("frames=\\d+ bytes=\\d+"),
            Regex("span=\\d+ fps=\\d+"),
            Regex("span=\\d+"),
            Regex("size=\\d+x\\d+ seconds=\\d+"),
            Regex("seconds=\\d+ bytes=\\d+"),
            Regex("sensor=\\d+ rotation=\\d+ front=(?:true|false)"),
            Regex("(?:mic|camcorder)_peak=-?\\d+"),
            Regex("mic_peak=\\d+ spool_peak=\\d+ frames=\\d+ written=\\d+" +
                "(?: loud_chunks=\\d+ chunks=\\d+)?"),
            Regex("mic_peak=-?\\d+ camcorder_peak=-?\\d+"),
            Regex("mic_no_player=-?\\d+ camcorder_no_player=-?\\d+ " +
                "mic_with_player=-?\\d+ camcorder_with_player=-?\\d+"),
            Regex("source=(?:default|mic|camcorder|voice_recognition|voice_communication|" +
                "unprocessed|other)\\(-?\\d+\\) peak=-?\\d+ routed=(?:none|builtin_mic|bt_sco|" +
                "wired_headset|usb_device|usb_headset|telephony|fm_tuner|other)\\(-?\\d+\\)"),
            Regex("source=(?:default|mic|camcorder|voice_recognition|voice_communication|" +
                "unprocessed|other)\\(-?\\d+\\) room=-?\\d+ speech=-?\\d+ " +
                "chunks=\\d+ loud=\\d+"),
            Regex("input=(?:none|builtin_mic|bt_sco|wired_headset|usb_device|usb_headset|" +
                "telephony|fm_tuner|other)\\(-?\\d+\\) id=\\d+ name=[A-Za-z0-9 _-]{1,32}"),
            Regex("inputs=\\d+ selected=(?:none|builtin_mic|bt_sco|wired_headset|usb_device|" +
                "usb_headset|telephony|fm_tuner|other)\\(-?\\d+\\) bt=(?:true|false) " +
                "wired=(?:true|false) usb=(?:true|false) sco=(?:true|false) mode=-?\\d+ " +
                "mute=(?:true|false) vol=-?\\d+/-?\\d+ recs=\\d+ recsrc=\\d+"),
            Regex("mic_peak=-?\\d+ camcorder_peak=-?\\d+ source=(?:mic|camcorder)"),
            Regex("top=-?\\d+ screen=\\d+"),
            Regex("path=(?:sequential|seek) sampled=\\d+ of \\d+ candidates=\\d+"),
            Regex("store=(?:empty|[A-Za-z0-9.\\-]+:\\d+(?: [A-Za-z0-9.\\-]+:\\d+)*)"),
            Regex("ms=\\d+"),
            Regex("ms=\\d+ frames=\\d+ resync=\\d+"),
            Regex("ms=\\d+ video=\\d+ audio=\\d+"),
            Regex("gain=-?\\d+ before=-?\\d+ after=-?\\d+"),
            Regex("before=-?\\d+ after=-?\\d+ frames=\\d+ voice=\\d+"),
            Regex("frames=\\d+ pos=\\d+"),
            Regex("seconds=\\d+"),
            Regex("surface=(?:ok|none) video=\\d+x\\d+"),
            Regex("ms=\\d+ frames=\\d+ resync=\\d+ pos=\\d+"),
            Regex("source=(?:mic|camcorder)\\(-?\\d+\\) reason=(?:spoken|meter)\\(-?\\d+\\)"),
            Regex("from=(?:mic|camcorder)\\(-?\\d+\\) to=(?:mic|camcorder)\\(-?\\d+\\) " +
                "silent_peak=-?\\d+ answered=-?\\d+"),
        )
        return if (allowed.any { it.matches(detail) } ||
            detail in VERDICTS ||
            detail == "already in progress"
        ) {
            detail
        } else {
            "[details omitted]"
        }
    }

    /** Map arbitrary exception text to a closed set of non-content categories. */
    internal fun errorCategory(error: Throwable): String {
        val message = error.message.orEmpty().lowercase(Locale.US)
        return when {
            message.startsWith("host does not resolve:") -> "dns_resolution_failed"
            message.startsWith("host resolves to a private address:") -> "private_address_blocked"
            message.startsWith("host resolves to a cgnat address:") -> "cgnat_address_blocked"
            message.startsWith("host resolves to a ula address:") -> "ula_address_blocked"
            message.startsWith("page load failed or timed out:") -> "page_load_failed_or_timed_out"
            message.startsWith("no host:") -> "invalid_url_host"
            error is OutOfMemoryError -> "out_of_memory"
            error is java.net.UnknownHostException -> "dns_resolution_failed"
            error is java.net.SocketTimeoutException -> "network_timeout"
            error is java.io.IOException -> "io_error"
            else -> "operation_failed"
        }
    }

    @Synchronized
    fun log(
        context: Context,
        stage: String,
        event: String,
        ms: Long? = null,
        detail: String? = null
    ) {
        try {
            val line = JSONObject()
                .put("ts", iso.apply { timeZone = TimeZone.getDefault() }.format(Date()))
                .put("stage", stage)
                .put("event", event)
                .apply {
                    ms?.let { put("ms", it) }
                    detail?.let { put("detail", sanitize(it).take(500)) }
                }
                .toString()
            appendLine(current(context), line)
        } catch (_: Exception) {
            // Diagnostics must never break the app.
        }
    }

    internal fun appendLine(file: File, line: String) {
        file.parentFile?.mkdirs()
        if (file.length() > MAX_BYTES) {
            val prev = File(file.parentFile, "events-prev.log")
            prev.delete()
            file.renameTo(prev)
        }
        file.appendText(line + "\n")
    }

    /**
     * Newest-first tail for the on-device viewer, each line led by the
     * time it was written. He asked for that: an entry with no clock on it
     * cannot be lined up against anything that happened on the phone.
     */
    fun tail(context: Context, maxLines: Int = 200): String {
        val cur = current(context)
        if (!cur.exists()) return "(no diagnostics yet)"
        val lines = cur.readLines()
        return lines.takeLast(maxLines).joinToString("\n") { timedLine(it) }
    }

    /** One log line with its own time in front, for the viewer. */
    internal fun timedLine(line: String): String {
        val trimmed = line.trim()
        if (trimmed.isEmpty()) return trimmed
        return try {
            val at = JSONObject(trimmed).optString("ts", "")
            if (at.isEmpty()) trimmed else clockOf(at) + "  " + trimmed
        } catch (_: Exception) {
            trimmed
        }
    }

    private val clockFormat = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)

    /**
     * The wall-clock time of an entry's timestamp, or the timestamp itself.
     *
     * Parsed through a ParsePosition rather than the throwing overload: that
     * gives one failure path (null) instead of three (null, ParseException,
     * and a catch that answered the same way as the null check). The answer
     * for anything unreadable is the same as before - the stamp as written.
     */
    private fun clockOf(iso8601: String): String {
        val parsed = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSSXXX", Locale.US)
            .parse(iso8601, ParsePosition(0)) ?: return iso8601
        return clockFormat.format(parsed)
    }

    /** The stamp a header and an export file name share. */
    fun stamp(): String =
        SimpleDateFormat("yyyy-MM-dd-HHmm", Locale.US).format(Date())

    /**
     * What the log came from: which build, which phone, when, and how many
     * entries follow. Without it a reader has to guess the build from the
     * behaviour, which is exactly what happened tonight.
     */
    fun header(context: Context): String {
        val count = listOf(current(context), previous(context))
            .filter { it.exists() }
            .sumOf { file -> file.readLines().count { it.isNotBlank() } }
        return listOf(
            "bidik " + BuildConfig.VERSION_NAME + " (versionCode " + BuildConfig.VERSION_CODE + ")",
            "device: " + android.os.Build.MANUFACTURER + " " + android.os.Build.MODEL +
                ", Android " + android.os.Build.VERSION.RELEASE +
                " (API " + android.os.Build.VERSION.SDK_INT + ")",
            "export taken: " + SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date()),
            "entries: " + count
        ).joinToString("\n")
    }

    /** The export file: header first, then every entry, oldest first. */
    fun exportText(context: Context): String =
        header(context) + "\n\n" + fullText(context)

    /** Current log plus the retained previous generation, for export. */
    fun fullText(context: Context): String {
        val prev = previous(context)
        val cur = current(context)
        val sb = StringBuilder()
        if (prev.exists()) sb.append(prev.readText())
        if (cur.exists()) sb.append(cur.readText())
        return sb.toString().ifEmpty { "(no diagnostics yet)" }
    }
}
