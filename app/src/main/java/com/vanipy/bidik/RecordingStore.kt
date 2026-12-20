package com.vanipy.bidik

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Local store for screen recordings.
 *
 * Recordings are MP4 files in the app-private files dir (`recordings/`).
 * They are kept, never auto-deleted, and leave the phone only when the
 * user shares one explicitly from the app's list. They are gone when the
 * app's data is cleared.
 *
 * The "active" marker lets a reopened activity show the stop control while
 * a recording runs in the foreground service; it is a file name, never
 * content.
 */
object RecordingStore {
    private const val DIR = "recordings"
    private const val PREFS = "recording_state"
    private const val KEY_ACTIVE = "active"

    /** Maximum length of one recording; the service stops at this point. */
    const val MAX_DURATION_MS = 10L * 60L * 1000L

    /** Minimum free space required to start a recording (bytes). */
    const val MIN_FREE_BYTES = 200L * 1024L * 1024L

    fun dir(context: Context): File = File(context.filesDir, DIR)

    /** Fresh, non-colliding file for a new recording. */
    fun newRecordingFile(context: Context, now: Date = Date()): File {
        val dir = dir(context)
        dir.mkdirs()
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(now)
        var candidate = File(dir, "bidik-$stamp.mp4")
        var suffix = 1
        while (candidate.exists()) {
            candidate = File(dir, "bidik-$stamp-$suffix.mp4")
            suffix++
        }
        return candidate
    }

    /** Saved recordings, newest first. Non-MP4 leftovers are ignored. */
    fun list(context: Context): List<File> =
        dir(context).listFiles { f -> f.isFile && f.extension == "mp4" }
            ?.sortedByDescending { it.lastModified() }
            ?: emptyList()

    /**
     * Everything the user can share: recordings, exported GIFs and the
     * .motion.csv sidecars. A sidecar sits next to its video in the
     * newest-first order, since it is finalized right after the MP4.
     */
    fun listSharable(context: Context): List<File> =
        dir(context).listFiles { f ->
            f.isFile && (f.extension == "mp4" || f.extension == "gif" || f.extension == "csv")
        }
            ?.sortedByDescending { it.lastModified() }
            ?: emptyList()

    /** Fresh, non-colliding GIF file for a new export. */
    fun newGifFile(context: Context, now: Date = Date()): File {
        val dir = dir(context)
        dir.mkdirs()
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(now)
        var candidate = File(dir, "bidik-$stamp.gif")
        var suffix = 1
        while (candidate.exists()) {
            candidate = File(dir, "bidik-$stamp-$suffix.gif")
            suffix++
        }
        return candidate
    }

    /** Fresh, non-colliding MP4 file for a trimmed export. */
    fun newTrimmedVideoFile(context: Context, now: Date = Date()): File {
        val dir = dir(context)
        dir.mkdirs()
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(now)
        var candidate = File(dir, "bidik-$stamp-trim.mp4")
        var suffix = 1
        while (candidate.exists()) {
            candidate = File(dir, "bidik-$stamp-trim-$suffix.mp4")
            suffix++
        }
        return candidate
    }

    /**
     * Fresh, non-colliding MP4 for a cleaned copy. The original keeps its
     * own name and its own bytes.
     */
    fun newCleanedFile(context: Context, now: Date = Date()): File {
        val dir = dir(context)
        dir.mkdirs()
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(now)
        var candidate = File(dir, "bidik-$stamp-clean.mp4")
        var suffix = 1
        while (candidate.exists()) {
            candidate = File(dir, "bidik-$stamp-clean-$suffix.mp4")
            suffix++
        }
        return candidate
    }

    /**
     * Fresh, non-colliding MP4 for a louder copy. The original keeps its
     * own name and its own bytes.
     */
    fun newLouderFile(context: Context, now: Date = Date()): File {
        val dir = dir(context)
        dir.mkdirs()
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(now)
        var candidate = File(dir, "bidik-$stamp-louder.mp4")
        var suffix = 1
        while (candidate.exists()) {
            candidate = File(dir, "bidik-$stamp-louder-$suffix.mp4")
            suffix++
        }
        return candidate
    }

    /**
     * Fresh, non-colliding MP4 for a dub. The original keeps its own
     * name and its own bytes: a dub is always a new file beside it.
     */
    fun newDubFile(context: Context, now: Date = Date()): File {
        val dir = dir(context)
        dir.mkdirs()
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(now)
        var candidate = File(dir, "bidik-$stamp-dub.mp4")
        var suffix = 1
        while (candidate.exists()) {
            candidate = File(dir, "bidik-$stamp-dub-$suffix.mp4")
            suffix++
        }
        return candidate
    }

    /**
     * Deletes a saved recording by file name. Only files directly
     * inside the recordings directory can go, and the file an active
     * recording session is writing is never touched. Returns true when
     * a file was actually removed.
     */
    fun delete(context: Context, fileName: String): Boolean {
        val dir = dir(context).canonicalFile
        val target = File(dir, fileName).canonicalFile
        if (target.parentFile != dir) return false
        if (activeName(context) == fileName) return false
        val deleted = target.delete()
        if (deleted && target.extension == "mp4") {
            // A video's motion sidecar goes with it, never orphaned.
            File(dir, target.nameWithoutExtension + ".motion.csv").delete()
        }
        return deleted
    }

    fun setActive(context: Context, fileName: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_ACTIVE, fileName).apply()
    }

    fun activeName(context: Context): String? =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_ACTIVE, null)

    fun clearActive(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().remove(KEY_ACTIVE).apply()
    }

    /**
     * Bounded free-space check so a recording cannot fill the phone.
     *
     * [usable] is the space reading, taken from the directory by default. It is
     * a parameter so the "not enough room" answer can be tested: a build host
     * never has less than [MIN_FREE_BYTES] free, and a refusal that no test has
     * ever seen is a refusal nobody knows works.
     */
    fun hasFreeSpace(
        context: Context,
        dir: File = dir(context),
        usable: (File) -> Long = { it.usableSpace }
    ): Boolean {
        val target = if (dir.exists()) dir else context.filesDir
        return usable(target) >= MIN_FREE_BYTES
    }

    /**
     * H.264 bit rate for a given frame size, capped so a long recording
     * stays a bounded size. Roughly 5 bits per pixel at 30fps.
     */
    fun videoBitRate(width: Int, height: Int): Int {
        val raw = width.toLong() * height.toLong() * 5L
        return raw.coerceIn(1_000_000L, 20_000_000L).toInt()
    }

    /** Small JSON summary for status lines; never content. */
    fun summary(context: Context): String {
        val files = list(context)
        val bytes = files.sumOf { it.length() }
        return JSONObject()
            .put("count", files.size)
            .put("bytes", bytes)
            .toString()
    }

    /**
     * One-line inventory of the recordings dir for the diagnostics
     * log: app-generated file names with byte sizes. Logged around
     * every save and delete so a vanishing file shows up in the log.
     */
    fun inventory(context: Context): String {
        val files = listSharable(context)
        if (files.isEmpty()) return "empty"
        return files.joinToString(" ") { "${it.name}:${it.length()}" }
    }
}
