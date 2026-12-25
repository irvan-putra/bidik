package com.vanipy.bidik

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.MediaRecorder

/**
 * Every microphone source the phone will open, measured one at a time.
 *
 * The dub records from the built-in microphone and the built-in microphone
 * hands it 84 counts of 32767 over sixteen seconds, while the same phone
 * once gave the camcorder source 1313 through the same code. The app picks
 * a source and the system picks the device, so the question is not only
 * "which device" but "which source, and where does it land".
 *
 * This opens each source in turn for a fraction of a second, reads it, and
 * records the peak and the device it actually routed from. Names and numbers
 * only: nothing here is free text, and the export allowlist carries these
 * exact shapes.
 */
internal object MicDeviceProbe {

    /** One source, one reading. */
    data class Reading(
        /** The MediaRecorder source constant that was asked for. */
        val source: Int,
        /** Peak absolute sample, 0 to 32767, or -1 when the source refused to open. */
        val peak: Int,
        /** The AudioDeviceInfo type the reading actually came from, 0 when unknown. */
        val routed: Int
    )

    /** One input device the system offers. */
    data class Device(val type: Int, val id: Int, val name: String)

    /**
     * The sources worth asking for. UNPROCESSED is API 24 and the phone is
     * API 26, so it is safe to include.
     */
    val SOURCES = listOf(
        MediaRecorder.AudioSource.DEFAULT,
        MediaRecorder.AudioSource.MIC,
        MediaRecorder.AudioSource.CAMCORDER,
        MediaRecorder.AudioSource.VOICE_RECOGNITION,
        MediaRecorder.AudioSource.VOICE_COMMUNICATION,
        MediaRecorder.AudioSource.UNPROCESSED
    )

    fun sourceName(source: Int): String = when (source) {
        MediaRecorder.AudioSource.DEFAULT -> "default"
        MediaRecorder.AudioSource.MIC -> "mic"
        MediaRecorder.AudioSource.CAMCORDER -> "camcorder"
        MediaRecorder.AudioSource.VOICE_RECOGNITION -> "voice_recognition"
        MediaRecorder.AudioSource.VOICE_COMMUNICATION -> "voice_communication"
        MediaRecorder.AudioSource.UNPROCESSED -> "unprocessed"
        else -> "other"
    }

    /** The line for one source. */
    fun detail(reading: Reading): String =
        "source=${sourceName(reading.source)}(${reading.source}) " +
            "peak=${reading.peak} routed=${AudioRoute.typeName(reading.routed)}(${reading.routed})"

    /** The line for one input device. */
    fun deviceDetail(device: Device): String =
        "input=${AudioRoute.typeName(device.type)}(${device.type}) id=${device.id} " +
            "name=${safeName(device.name)}"

    /**
     * Device names are whatever the phone's firmware says. They are kept to
     * letters, digits, spaces, dashes and underscores, capped, so the export
     * stays a bounded shape rather than free text.
     */
    fun safeName(name: String): String {
        val cleaned = name.map { c ->
            if (c.isLetterOrDigit() || c == ' ' || c == '-' || c == '_') c else ' '
        }.joinToString("").trim().replace(Regex(" +"), " ")
        return if (cleaned.isEmpty()) "unnamed" else cleaned.take(32)
    }

    /** Every input device the system offers right now. */
    fun devices(context: Context): List<Device> {
        val audio = context.getSystemService(Context.AUDIO_SERVICE)
            as? android.media.AudioManager ?: return emptyList()
        return try {
            audio.getDevices(android.media.AudioManager.GET_DEVICES_INPUTS).map { info ->
                Device(info.type, info.id, safeName(info.productName.toString()))
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    /** Reads one source for [millis] and reports what it answered. */
    fun probe(
        source: Int,
        millis: Int = 300,
        sampleRate: Int,
        session: () -> MicSession = { MicCapture(source, sampleRate) },
    ): Reading {
        val capture = session()
        if (!capture.open()) return Reading(source, -1, 0)
        if (!capture.start()) {
            capture.release()
            return Reading(source, -1, 0)
        }
        return try {
            val buffer = ShortArray(sampleRate / 10)
            var peak = 0
            val deadline = System.currentTimeMillis() + millis
            while (System.currentTimeMillis() < deadline) {
                val read = capture.read(buffer, 0, buffer.size)
                if (read > 0) {
                    val chunk = MicProbe.peakOf(buffer, read)
                    if (chunk > peak) peak = chunk
                }
            }
            Reading(source, peak, capture.routedType())
        } catch (_: Exception) {
            Reading(source, -1, 0)
        } finally {
            capture.release()
        }
    }

    /** The source that answered loudest, or MIC when none did. */
    fun bestSource(readings: List<Reading>): Int =
        readings.maxByOrNull { it.peak }?.takeIf { it.peak >= MicProbe.SILENT_PEAK }?.source
            ?: MediaRecorder.AudioSource.MIC

    /**
     * One sentence for the export.
     *
     * This used to say "no microphone source carried a signal" whenever
     * nothing cleared [MicProbe.SILENT_PEAK], and a quiet room never does:
     * room tone sits around 40 to 70 counts of 32767, which is -56 dBFS. The
     * sentence sent two days chasing a broken microphone that was working
     * the whole time. A quiet room now reads as a quiet room, and only
     * digital silence is called silence.
     */
    fun verdict(readings: List<Reading>): String {
        if (readings.isEmpty()) return "no microphone source could be opened"
        if (readings.all { it.peak < 0 }) return "every microphone source refused to open"
        // Empty returned above, so there is always a loudest: reduce keeps the
        // sentence honest without a null arm that can never run.
        val loudest = readings.reduce { a, b -> if (b.peak > a.peak) b else a }
        val roomOnly = readings.filter { it.peak > 0 }
        return when {
            roomOnly.isEmpty() -> "every microphone source read digital silence"
            loudest.peak < MicProbe.SILENT_PEAK ->
                "the sources carried room tone, not a voice"
            else -> "the " + sourceName(loudest.source) + " source carried a voice"
        }
    }

    /** What a source did while he was asked to speak. */
    data class Speech(
        val source: Int,
        /** Peak over the first quiet moment, before he starts. */
        val roomPeak: Int,
        /** Loudest peak while he was asked to speak. */
        val speechPeak: Int,
        /** Chunks read while he was asked to speak, and how many cleared the bar. */
        val chunks: Int,
        val loudChunks: Int
    )

    fun speechDetail(s: Speech): String =
        "source=${sourceName(s.source)}(${s.source}) room=${s.roomPeak} speech=${s.speechPeak} " +
            "chunks=${s.chunks} loud=${s.loudChunks}"

    /**
     * The verdict for the spoken measurement. This is the one that answers
     * "is the microphone working", because it compares the same source
     * against itself with a voice in the room.
     */
    fun speechVerdict(s: Speech): String = when {
        s.speechPeak <= 0 -> "the microphone is digitally silent"
        s.speechPeak < MicProbe.SILENT_PEAK -> "the microphone hears the room but not a voice"
        s.speechPeak <= s.roomPeak * 2 -> "the microphone hears a voice, only barely above the room"
        else -> "the microphone hears a voice"
    }

    /**
     * Reads [source] for a quiet moment, then for [speakMillis] while the
     * caller asks him to talk, and reports both peaks. One source, one
     * capture, so the two numbers are comparable.
     */
    fun measureSpeech(
        source: Int,
        roomMillis: Int = 400,
        speakMillis: Int = 3_000,
        sampleRate: Int,
        onLevel: (Int) -> Unit = {}
    ): Speech {
        val capture = MicCapture(source, sampleRate)
        if (!capture.open() || !capture.start()) {
            capture.release()
            return Speech(source, 0, -1, 0, 0)
        }
        return try {
            val buffer = ShortArray(sampleRate / 10)
            var room = 0
            var speech = 0
            var chunks = 0
            var loud = 0
            val roomDeadline = System.currentTimeMillis() + roomMillis
            while (System.currentTimeMillis() < roomDeadline) {
                val read = capture.read(buffer, 0, buffer.size)
                if (read > 0) room = maxOf(room, MicProbe.peakOf(buffer, read))
            }
            val speakDeadline = System.currentTimeMillis() + speakMillis
            while (System.currentTimeMillis() < speakDeadline) {
                val read = capture.read(buffer, 0, buffer.size)
                if (read > 0) {
                    val chunk = MicProbe.peakOf(buffer, read)
                    chunks++
                    if (chunk >= MicProbe.SILENT_PEAK) loud++
                    speech = maxOf(speech, chunk)
                    onLevel(chunk)
                }
            }
            Speech(source, room, speech, chunks, loud)
        } catch (_: Exception) {
            Speech(source, 0, -1, 0, 0)
        } finally {
            capture.release()
        }
    }

    /** Kept for the tests: the type of a device list entry by name. */
    fun typeOf(device: Device): Int = device.type

    /** Whether a reading came from the built-in microphone. */
    fun onBuiltIn(reading: Reading): Boolean =
        reading.routed == AudioDeviceInfo.TYPE_BUILTIN_MIC
}
