package com.vanipy.bidik

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.os.Bundle
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.widget.Button
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.io.File
import java.util.Locale

/**
 * Dub one saved recording: play the picture and record a fresh voice over
 * it, then save the result as a new file.
 *
 * The original is only ever read. The dub lands beside it as
 * `bidik-<stamp>-dub.mp4` with the same picture and the new audio as its
 * one sound track.
 *
 * The old sound is silenced while a take is recorded, so the microphone
 * hears him and not the speaker ([DubAudio]); the "Hear the old sound"
 * toggle brings it back for a dub done in headphones.
 *
 * Sync: the player is the clock (see [DubRecorder]), so pausing and
 * seeking are allowed and the voice stays with the picture.
 */
class DubActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_SOURCE = "source"
        const val EXTRA_DUBBED = "dubbed"
        const val EXTRA_ERROR = "error"
        const val EXTRA_LEVELS = "levels"
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    private lateinit var surfaceView: SurfaceView
    private lateinit var playBtn: Button
    private lateinit var saveBtn: Button
    private lateinit var closeBtn: Button
    private lateinit var hearOldSound: CheckBox
    private lateinit var boostVoice: CheckBox
    private lateinit var timeText: TextView
    private lateinit var statusText: TextView

    private var player: MediaPlayer? = null
    private var source: File? = null
    private var spool: DubSpool? = null
    private var recorder: DubRecorder? = null
    private var playing = false
    private var saving = false
    private var prepared = false
    private var durationMs = 0L
    private var recorderStarted = false

    /** Last volume put on the player; the render test reads it. */
    internal var appliedVolume: Float = -1f
        private set

    private val microphonePermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            refreshStatus()
            if (!granted) {
                statusText.text = "the microphone is not allowed, so a dub cannot be recorded"
            }
        }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val name = intent.getStringExtra(EXTRA_SOURCE)
        val file = if (name == null) null else File(RecordingStore.dir(this), name)
        if (file == null || !file.isFile) {
            finishWithError("that recording is not on this phone any more")
            return
        }
        source = file
        spool = DubSpool(DubSpool.newFile(cacheDir))

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.BLACK)
            setPadding(dp(12), dp(12), dp(12), dp(12))
        }
        root.addView(TextView(this).apply {
            text = "Dub ${file.name}"
            setTextColor(Color.WHITE)
            textSize = 16f
            setPadding(0, 0, 0, dp(8))
        })
        surfaceView = SurfaceView(this).apply { setBackgroundColor(Color.BLACK) }
        root.addView(
            surfaceView,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
        )
        timeText = TextView(this).apply {
            text = "0:00 / 0:00"
            setTextColor(Color.WHITE)
            setPadding(0, dp(6), 0, dp(6))
        }
        root.addView(timeText)
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        playBtn = Button(this).apply {
            text = "Play"
            setOnClickListener { togglePlay() }
        }
        saveBtn = Button(this).apply {
            text = "Save dub"
            isEnabled = false
            setOnClickListener { saveDub() }
        }
        closeBtn = Button(this).apply {
            text = "Close"
            setOnClickListener { finish() }
        }
        row.addView(
            playBtn,
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        )
        row.addView(
            saveBtn,
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        )
        row.addView(
            closeBtn,
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        )
        root.addView(row)
        // On a black screen the default (dark) box is invisible when it
        // is unchecked, which makes the option look like plain text.
        val whiteBox = ColorStateList.valueOf(Color.WHITE)
        hearOldSound = CheckBox(this).apply {
            text = "Hear the old sound"
            setTextColor(Color.WHITE)
            textSize = 13f
            buttonTintList = whiteBox
            isChecked = RecordOptions.dubSoundAudible(this@DubActivity)
            setOnCheckedChangeListener { _, checked ->
                RecordOptions.setDubSoundAudible(this@DubActivity, checked)
                applyPlayerVolume()
            }
        }
        root.addView(hearOldSound)
        boostVoice = CheckBox(this).apply {
            text = "Make the voice louder"
            setTextColor(Color.WHITE)
            textSize = 13f
            buttonTintList = whiteBox
            isChecked = RecordOptions.dubBoost(this@DubActivity)
            setOnCheckedChangeListener { _, checked ->
                RecordOptions.setDubBoost(this@DubActivity, checked)
            }
        }
        root.addView(boostVoice)
        statusText = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 13f
            setPadding(0, dp(8), 0, 0)
        }
        root.addView(statusText)
        root.addView(TextView(this).apply {
            text = "The old sound is muted while you record, so the speaker " +
                "stays out of the take. Turn on \"Hear the old sound\" with " +
                "headphones if you want it as a guide."
            setTextColor(Color.LTGRAY)
            textSize = 12f
            setPadding(0, dp(6), 0, 0)
        })
        setContentView(root)

        surfaceView.holder.addCallback(object : SurfaceHolder.Callback {
            override fun surfaceCreated(holder: SurfaceHolder) {
                attachDisplay(holder)
            }

            override fun surfaceChanged(holder: SurfaceHolder, format: Int, w: Int, h: Int) {
                attachDisplay(holder)
            }

            override fun surfaceDestroyed(holder: SurfaceHolder) {}
        })
        openPlayer(file)
        refreshStatus()
        if (!microphoneGranted()) {
            microphonePermission.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    private fun openPlayer(file: File) {
        val mp = MediaPlayer()
        player = mp
        try {
            mp.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
                    .build()
            )
            mp.setOnPreparedListener { preparedPlayer ->
                prepared = true
                durationMs = preparedPlayer.duration.toLong()
                preparedPlayer.isLooping = false
                applyPlayerVolume()
                attachDisplay(surfaceView.holder)
                refreshTime()
                refreshStatus()
            }
            mp.setOnCompletionListener {
                playing = false
                playBtn.text = "Play"
                // The picture ended; stop capturing so the spool's length
                // is final and Save can start straight away.
                if (recorderStarted) stopRecorder()
                refreshStatus()
            }
            mp.setOnErrorListener { _, _, _ ->
                prepared = false
                statusText.text = "this recording could not be opened for dubbing"
                playBtn.isEnabled = false
                true
            }
            mp.setDataSource(file.absolutePath)
            mp.prepareAsync()
        } catch (e: Exception) {
            prepared = false
            statusText.text = "this recording could not be opened for dubbing"
            playBtn.isEnabled = false
        }
    }

    private fun attachDisplay(holder: SurfaceHolder) {
        val mp = player ?: return
        if (holder.surface?.isValid != true) return
        try {
            mp.setDisplay(holder)
        } catch (_: Exception) {
            // A display that cannot be attached yet is retried on the next
            // surface change; playback itself does not depend on it.
        }
    }

    private fun microphoneGranted(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED

    private fun format(ms: Long): String {
        val total = ms.coerceAtLeast(0L) / 1000L
        return String.format(Locale.US, "%d:%02d", total / 60L, total % 60L)
    }

    private fun refreshTime() {
        val position = player?.currentPosition?.toLong() ?: 0L
        timeText.text = "${format(position)} / ${format(durationMs)}"
    }

    /**
     * Puts the right volume on the player: silent while a take is being
     * recorded unless the guide track is asked for. Called whenever the
     * recording state or the toggle changes.
     */
    internal fun applyPlayerVolume(recording: Boolean = recorderStarted) {
        val volume = DubAudio.playerVolume(
            recording = recording,
            hearOldSound = hearOldSound.isChecked
        )
        appliedVolume = volume
        try {
            player?.setVolume(volume, volume)
        } catch (_: Exception) {
            // The player may be between states; the next call re-applies.
        }
    }

    /** Applies the volume for [recording] and returns what the player got. */
    internal fun appliedVolumeFor(recording: Boolean): Float {
        applyPlayerVolume(recording)
        return appliedVolume
    }

    private fun refreshStatus() {
        if (!microphoneGranted()) {
            statusText.text = "the microphone is not allowed yet"
            playBtn.isEnabled = false
            return
        }
        // Play waits for the player to know the file: starting an
        // un-prepared player is how a black screen with a dead button
        // happens.
        playBtn.isEnabled = !saving && prepared
        saveBtn.isEnabled = !saving && (recorder?.framesWritten ?: 0L) > 0L
        if (saving) return
        statusText.text = when {
            !prepared -> "opening the recording..."
            playing -> if (hearOldSound.isChecked) {
                "playing and recording your voice - the old sound is on as a guide"
            } else {
                "playing and recording your voice - the old sound is muted"
            }
            (recorder?.framesWritten ?: 0L) > 0L ->
                "recorded ${format(spool?.durationMs ?: 0L)} - save it, or play again to redo a part"
            else -> "press Play to start; the microphone records while the picture plays"
        }
    }

    private fun togglePlay() {
        if (saving) return
        if (!microphoneGranted()) {
            microphonePermission.launch(Manifest.permission.RECORD_AUDIO)
            return
        }
        val mp = player ?: return
        if (playing) {
            mp.pause()
            playing = false
            playBtn.text = "Play"
            refreshStatus()
            return
        }
        if (!recorderStarted && !startRecorder()) return
        if (durationMs > 0 && mp.currentPosition >= durationMs - 50) {
            mp.seekTo(0)
        }
        try {
            mp.start()
        } catch (e: Exception) {
            statusText.text = "this recording could not be played"
            return
        }
        playing = true
        playBtn.text = "Pause"
        applyPlayerVolume()
        DiagLog.log(this, "dub", "play")
        refreshStatus()
    }

    private fun startRecorder(): Boolean {
        val spool = this.spool ?: return false
        val recorder = DubRecorder(
            spool,
            isPlaying = { playing },
            playerPositionMs = { player?.currentPosition?.toLong() ?: 0L },
            limitMs = { durationMs }
        )
        return try {
            recorder.prepare()
            recorder.start()
            this.recorder = recorder
            recorderStarted = true
            applyPlayerVolume()
            DiagLog.log(this, "dub", "start", detail = "ms=$durationMs")
            true
        } catch (e: Exception) {
            DiagLog.log(this, "dub", "failed", detail = "category=${DiagLog.errorCategory(e)}")
            statusText.text = "the microphone could not start, so nothing was recorded"
            false
        }
    }

    private fun stopRecorder() {
        val recorder = this.recorder ?: return
        val frames = recorder.stop()
        this.recorder = null
        recorderStarted = false
        applyPlayerVolume()
        DiagLog.log(
            this, "dub", "stop",
            detail = "ms=${spool?.durationMs ?: 0L} frames=$frames resync=${recorder.resyncs}"
        )
    }

    private fun saveDub() {
        if (saving) return
        val source = this.source ?: return
        val spool = this.spool ?: return
        player?.let {
            try {
                it.pause()
            } catch (_: Exception) {
            }
        }
        playing = false
        playBtn.text = "Play"
        stopRecorder()
        if (spool.frames <= 0L) {
            statusText.text = "nothing was recorded yet - press Play first"
            return
        }
        saving = true
        playBtn.isEnabled = false
        saveBtn.isEnabled = false
        closeBtn.isEnabled = false
        val target = RecordingStore.newDubFile(this)
        statusText.text = "saving the dub..."
        scope.launch(Dispatchers.Default) {
            val started = System.currentTimeMillis()
            try {
                val result = DubMuxer.dub(
                    source, spool, target, boost = boostVoice.isChecked
                ) { done, total ->
                    val percent = if (total > 0) (done * 100L / total).toInt() else 0
                    launch(Dispatchers.Main) {
                        statusText.text = "saving the dub... $percent%"
                    }
                }
                DiagLog.log(
                    this@DubActivity, "dub", "saved",
                    ms = System.currentTimeMillis() - started,
                    detail = "ms=${result.durationMs} video=${result.videoSamples} " +
                        "audio=${result.audioSamples}"
                )
                launch(Dispatchers.Main) {
                    saving = false
                    closeBtn.isEnabled = true
                    setResult(
                        RESULT_OK,
                        Intent()
                            .putExtra(EXTRA_DUBBED, target.name)
                            .putExtra(EXTRA_LEVELS, result.levelLine())
                    )
                    finish()
                }
            } catch (e: Exception) {
                DiagLog.log(
                    this@DubActivity, "dub", "failed",
                    ms = System.currentTimeMillis() - started,
                    detail = "category=${DiagLog.errorCategory(e)}"
                )
                launch(Dispatchers.Main) {
                    saving = false
                    playBtn.isEnabled = true
                    saveBtn.isEnabled = true
                    closeBtn.isEnabled = true
                    statusText.text = "the dub could not be saved; the original is untouched"
                }
            }
        }
    }

    private fun finishWithError(message: String) {
        setResult(RESULT_CANCELED, Intent().putExtra(EXTRA_ERROR, message))
        finish()
    }

    override fun onPause() {
        super.onPause()
        if (playing) {
            try {
                player?.pause()
            } catch (_: Exception) {
            }
            playing = false
            playBtn.text = "Play"
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        recorder?.releaseQuietly()
        recorder = null
        try {
            player?.reset()
        } catch (_: Exception) {
        }
        try {
            player?.release()
        } catch (_: Exception) {
        }
        player = null
        spool?.delete()
        spool = null
        scope.cancel()
    }
}
