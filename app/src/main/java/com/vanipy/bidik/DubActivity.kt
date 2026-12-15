package com.vanipy.bidik

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Bundle
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.VideoView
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
 * Sync: the player is the clock (see [DubRecorder]), so pausing and
 * seeking are allowed and the voice stays with the picture.
 *
 * The microphone hears the speaker, so the screen says plainly that
 * headphones keep the old sound out of the new take.
 */
class DubActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_SOURCE = "source"
        const val EXTRA_DUBBED = "dubbed"
        const val EXTRA_ERROR = "error"
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    private lateinit var videoView: VideoView
    private lateinit var playBtn: Button
    private lateinit var saveBtn: Button
    private lateinit var closeBtn: Button
    private lateinit var timeText: TextView
    private lateinit var statusText: TextView

    private var source: File? = null
    private var spool: DubSpool? = null
    private var recorder: DubRecorder? = null
    private var playing = false
    private var saving = false
    private var durationMs = 0L
    private var recorderStarted = false
    private var prepared = false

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
        videoView = VideoView(this).apply { setBackgroundColor(Color.BLACK) }
        root.addView(
            videoView,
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
        statusText = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 13f
            setPadding(0, dp(8), 0, 0)
        }
        root.addView(statusText)
        root.addView(TextView(this).apply {
            text = "Headphones: otherwise the microphone also records the " +
                "old sound coming out of the speaker."
            setTextColor(Color.LTGRAY)
            textSize = 12f
            setPadding(0, dp(6), 0, 0)
        })
        setContentView(root)

        videoView.setOnPreparedListener { player ->
            durationMs = player.duration.toLong()
            player.isLooping = false
            prepared = true
            refreshTime()
            refreshStatus()
        }
        videoView.setOnCompletionListener {
            playing = false
            playBtn.text = "Play"
            // The picture ended; stop capturing so the spool's length is
            // final and Save can start straight away.
            if (recorderStarted) stopRecorder()
            refreshStatus()
        }
        // A file the phone's player cannot open must say so instead of
        // leaving a black rectangle with buttons that do nothing.
        videoView.setOnErrorListener { _, _, _ ->
            prepared = false
            statusText.text = "this recording could not be opened for dubbing"
            playBtn.isEnabled = false
            true
        }
        try {
            videoView.setVideoPath(file.absolutePath)
        } catch (e: Exception) {
            statusText.text = "this recording could not be opened for dubbing"
            playBtn.isEnabled = false
        }
        refreshStatus()
        if (!microphoneGranted()) {
            microphonePermission.launch(Manifest.permission.RECORD_AUDIO)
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
        timeText.text = "${format(videoView.currentPosition.toLong())} / ${format(durationMs)}"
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
            playing -> "playing and recording your voice - pause or seek as you like"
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
        if (playing) {
            videoView.pause()
            playing = false
            playBtn.text = "Play"
            refreshStatus()
            return
        }
        if (!recorderStarted && !startRecorder()) return
        if (durationMs > 0 && videoView.currentPosition >= durationMs - 50) {
            videoView.seekTo(0)
        }
        videoView.start()
        playing = true
        playBtn.text = "Pause"
        DiagLog.log(this, "dub", "play")
        refreshStatus()
    }

    private fun startRecorder(): Boolean {
        val spool = this.spool ?: return false
        val recorder = DubRecorder(
            spool,
            isPlaying = { playing },
            playerPositionMs = { videoView.currentPosition.toLong() },
            limitMs = { durationMs }
        )
        return try {
            recorder.prepare()
            recorder.start()
            this.recorder = recorder
            recorderStarted = true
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
        DiagLog.log(
            this, "dub", "stop",
            detail = "ms=${spool?.durationMs ?: 0L} frames=$frames resync=${recorder.resyncs}"
        )
    }

    private fun saveDub() {
        if (saving) return
        val source = this.source ?: return
        val spool = this.spool ?: return
        videoView.pause()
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
                val result = DubMuxer.dub(source, spool, target) { done, total ->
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
                    setResult(RESULT_OK, Intent().putExtra(EXTRA_DUBBED, target.name))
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
            videoView.pause()
            playing = false
            playBtn.text = "Play"
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        recorder?.releaseQuietly()
        recorder = null
        spool?.delete()
        spool = null
        scope.cancel()
    }
}
