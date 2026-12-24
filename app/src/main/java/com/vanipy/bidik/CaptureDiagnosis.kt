package com.vanipy.bidik

/**
 * Two readings of the dub screen's microphone, and what they mean.
 *
 * The dub screen has always probed the microphone with a MediaPlayer open in
 * the same process, playing the clip he is dubbing over. The camera screen
 * has no MediaPlayer at all. His 0.1.36 take came back as a low-passed room
 * rumble with no voice in it, at a steady -31 dBFS for the whole sixteen
 * seconds, and the capture code turned out not to be the difference.
 *
 * So the screen now takes the same reading twice: once as the dub screen
 * opens, before any player exists, and once at record start with the player
 * open. Comparing them is what tells a platform capture profile - the
 * microphone quietened because a media session is live - apart from a
 * microphone that is quiet in both, which points at the phone rather than
 * at this screen.
 */
internal object CaptureDiagnosis {

    /** What counts as a real signal, the same bar the camera probe uses. */
    const val THRESHOLD = MicProbe.SILENT_PEAK

    data class Readings(
        val micWithoutPlayer: Int,
        val camcorderWithoutPlayer: Int,
        val micWithPlayer: Int,
        val camcorderWithPlayer: Int
    )

    /** The one line the diagnostics export carries. */
    fun detail(readings: Readings): String =
        "mic_no_player=${readings.micWithoutPlayer} " +
            "camcorder_no_player=${readings.camcorderWithoutPlayer} " +
            "mic_with_player=${readings.micWithPlayer} " +
            "camcorder_with_player=${readings.camcorderWithPlayer}"

    /** The probe line taken with no player in the process. */
    fun probeDetail(micPeak: Int, camcorderPeak: Int): String =
        "mic_peak=$micPeak camcorder_peak=$camcorderPeak"

    /**
     * The take's own line: what the microphone handed over, what the spool
     * ended up holding, and how many chunks carried signal.
     */
    fun levelsDetail(
        micPeak: Int,
        spoolPeak: Int,
        frames: Long,
        written: Long,
        loudChunks: Int,
        chunks: Int
    ): String = "mic_peak=$micPeak spool_peak=$spoolPeak frames=$frames written=$written " +
        "loud_chunks=$loudChunks chunks=$chunks"

    /** The plain sentence that says which of the two it is. */
    fun verdict(readings: Readings): String {
        val quietWithout = readings.micWithoutPlayer < THRESHOLD
        val quietWith = readings.micWithPlayer < THRESHOLD
        val camcorderAnswers = maxOf(
            readings.camcorderWithoutPlayer, readings.camcorderWithPlayer
        ) >= THRESHOLD
        return when {
            !quietWithout && quietWith ->
                "the microphone answers with no player and goes quiet with one open"
            quietWithout && !quietWith ->
                "the microphone answers only while a player is open"
            // Reaching here means the first arm was false, so a microphone that
            // answers without a player also answers with one open: !quietWith is
            // always true here and testing it again would be a branch no reading
            // can take the other way.
            !quietWithout ->
                "the microphone answers with a player open and with none"
            camcorderAnswers ->
                "the microphone is quiet both ways while the camcorder source answers"
            else ->
                "the microphone is quiet with a player open and with none"
        }
    }

    private const val MIC = android.media.MediaRecorder.AudioSource.MIC
    private const val CAMCORDER = android.media.MediaRecorder.AudioSource.CAMCORDER
}
