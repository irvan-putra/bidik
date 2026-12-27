package com.vanipy.bidik

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.media.AudioAttributes
import android.media.MediaMetadataRetriever
import android.media.MediaPlayer
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.InputType
import android.view.Gravity
import android.view.MotionEvent
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.io.File
import kotlin.math.hypot

/**
 * Dub one saved recording: play the picture, read the script over it, and
 * record a fresh voice at the same time; then save the result as a new
 * file.
 *
 * The original is only ever read. The dub lands beside it as
 * `bidik-<stamp>-dub.mp4` with the same picture and the new audio as its
 * one sound track.
 *
 * Picture: a TextureView, which draws inside the view hierarchy. 0.1.27
 * used a SurfaceView and he saw a black rectangle with the clock frozen;
 * a SurfaceView is a separate layer punched into the window, and the
 * clock was only ever written once, when the player finished preparing.
 * Now the picture is drawn in the hierarchy, scaled and rotated to the
 * video's own numbers, and a ticker reads the player's real position a
 * few times a second so the clock and the script follow it.
 *
 * Script: the same one the camera screen uses - the same stored text, the
 * same size, width and drag position - scrolling in step with the video
 * rather than the fixed 20 s camera clip.
 *
 * The old sound is silenced while a take is recorded, so the microphone
 * hears him and not the speaker ([DubAudio]); the "Hear the old sound"
 * toggle brings it back for a dub done in headphones.
 */
class DubActivity : AppCompatActivity() {

    companion object {
        /** How long each source is measured before a take starts. */
        private const val MIC_PROBE_MS = 200

        /**
         * Whether a reading takes over the held peak: it is at least as loud as
         * the held one, or the hold has expired.
         *
         * The clock is a parameter rather than something this reads, because the
         * expiry arm was measured only when the meter happened to run for more
         * than a second and a half - which made DubActivity's coverage swing
         * between runs on identical code. A pure question can be asked directly.
         */
        internal fun takesHold(peak: Int, held: Int, sinceHeldMs: Long): Boolean =
            peak >= held || sinceHeldMs > LevelMeter.PEAK_HOLD_MS

        const val EXTRA_SOURCE = "source"
        const val EXTRA_DUBBED = "dubbed"
        const val EXTRA_ERROR = "error"
        const val EXTRA_LEVELS = "levels"

        /** How often the clock and the script read the player. */
        private const val TICK_MS = 200L

        /** Movement past this is a drag, not a tap, in dp. */
        private const val DRAG_SLOP_DP = 12f

        /** How long a playing picture may sit at zero before we say so. */
        internal const val STALL_MS = 2_000L

        /** What the meter says while the microphone has not answered yet. */
        internal const val CHECKING_NOTE = "checking the microphone..."

        /** How long each of the three counts shows before the picture runs. */
        internal const val COUNT_STEP_MS = 700L

        /** The count, big enough to read from arm's length. */
        private const val COUNTDOWN_TEXT_SP = 96f

        /** Three counts: three, two, one. */
        internal const val COUNT_STEPS = 3

        /**
         * What he is told when a take comes back with nothing on it, or null
         * when the take carried sound. A silent take he knows about costs a
         * retry; a silent file he finds afterwards costs his morning.
         */
        internal fun silentTakeMessage(peak: Int): String? =
            if (MicProbe.hasSignal(peak)) {
                null
            } else {
                "this take captured almost nothing (" + peak + " of 32767) - " +
                    "the microphone was not delivering sound, so record it again"
            }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val ticker = Handler(Looper.getMainLooper())

    private lateinit var pictureBox: FrameLayout
    private lateinit var picture: TextureView
    private lateinit var scriptScroll: ScrollView
    private lateinit var promptText: TextView
    private lateinit var hideScriptBtn: Button
    private lateinit var playBtn: Button
    private lateinit var saveBtn: Button
    private lateinit var closeBtn: Button
    private lateinit var hearOldSound: CheckBox
    private lateinit var boostVoice: CheckBox
    private lateinit var timeText: TextView
    private lateinit var statusText: TextView

    /**
     * The one button style on this screen: a label sits on one line and
     * scales down to fit its cell instead of wrapping.
     *
     * The camera screen got this first, after he sent a screenshot of its
     * labels breaking into columns. This screen had the same defect in its
     * own row - SCRIPT as SCRIP/T, WIDTH as WIDT/H - and the same fix is
     * right here: one line, text scaled to fit, four dp of side padding.
     */
    private fun button(): Button = Button(this).apply {
        // His phone draws these labels in capitals; setting it here keeps the
        // render honest and the width predictable.
        isAllCaps = true
        maxLines = 1
        isSingleLine = true
        setPadding(dp(4f).toInt(), paddingTop, dp(4f).toInt(), paddingBottom)
        setAutoSizeTextTypeUniformWithConfiguration(
            9, 14, 1, android.util.TypedValue.COMPLEX_UNIT_SP
        )
        gravity = android.view.Gravity.CENTER
    }

    /** One cell of a button row: equal height, width by weight. */
    private fun cell(weight: Float = 1f) =
        LinearLayout.LayoutParams(0, dp(46f).toInt(), weight)

    private var player: MediaPlayer? = null
    private lateinit var meter: LevelMeterView
    private lateinit var meterNote: TextView
    private var meterRunner: MicLevelRunner? = null
    private var meterHeld = 0
    private var meterHeldAt = 0L
    private var pictureSurface: Surface? = null
    private var source: File? = null
    private var spool: DubSpool? = null
    private var recorder: DubRecorder? = null
    private var playing = false
    private var saving = false
    private var prepared = false
    /**
     * The player refused the recording, so the screen has nothing to say
     * afterwards. Set in the catch that writes the reason, and read by
     * refreshStatus: without it the status line written there was replaced a
     * moment later by "opening the recording...", which is what he saw on a
     * phone - a screen that said it was opening, forever, with Play disabled.
     */
    private var openFailed = false
    private var durationMs = 0L
    private var recorderStarted = false
    private var surfaceAttached = false
    private var rotationDegrees = 0
    private var videoWidth = 0
    private var videoHeight = 0
    private var playStartedAt = 0L
    private var stalledReported = false
    private var tickerRunning = false
    private var lastBoxW = -1
    private var lastBoxH = -1

    private var textSizeSp = 26f
    private var widthPercent = 100
    private var offsetX = 0
    private var offsetY = 0
    private var scriptHidden = false
    private var dragging = false
    private var dragStartX = 0f
    private var dragStartY = 0f
    private var dragBaseX = 0
    private var dragBaseY = 0

    /** Where the clock reads from; the tests replace this. */
    internal var positionSource: () -> Long = ::playerPositionOrZero

    /**
     * The default clock, with its two answers on two lines.
     *
     * It was a one-line lambda - `player?.currentPosition?.toLong() ?: 0L` -
     * and the gate could not tell the two arms apart: the line read as covered
     * when one arm ran and missed when the other did, whichever test happened
     * to be in the suite that day. Two lines make each answer visible, and each
     * has a test that asks for it.
     */
    private fun playerPositionOrZero(): Long {
        val open = player ?: return 0L
        return open.currentPosition.toLong()
    }

    /**
     * The muxer the save runs through.
     *
     * A seam, because the encoder cannot run off a phone: without it the success
     * side of the save - the progress line, the result the screen hands back and
     * the screen closing itself - is only ever measured on a device.
     */
    internal var dubMuxer: (File, DubSpool, File, Boolean, ((Long, Long) -> Unit)?) -> DubMuxer.Result =
        { source, spool, target, boost, onProgress -> DubMuxer.dub(source, spool, target, boost, onProgress) }

    /** When this screen started opening, so the ready line can carry the cost. */
    private var openedAt = 0L

    /** Set while the microphone sweep runs behind the screen. */
    @Volatile
    private var probeRunning = false

    /**
     * Set when a take is asked for, so the sweep gives the microphone up
     * instead of finishing its list. The take measures the microphone itself
     * and cannot do that while another client holds it.
     */
    @Volatile
    private var probeAbort = false

    /** Cleared in onDestroy: a callback that lands after that must do nothing. */
    private var uiAlive = true

    private lateinit var countdownView: TextView

    /** Where the countdown has got to, 3, 2, 1, then 0 and the picture runs. */
    private var countdown = 0

    /** The running countdown, so leaving the screen can stop it. */
    private var countdownJob: Job? = null

    /** The peak the last take captured, for the warning at its end. */
    private var lastTakePeak = 0

    /** Set once the sweep thread is actually running. */
    @Volatile
    private var probeStarted = false

    /** Opened when the sweep has answered, so a take never measures on top of it. */
    private val probeFinished = java.util.concurrent.CountDownLatch(1)

    /** What the microphone measured with no player in this process. */
    internal var micWithoutPlayer: Int = -1
        private set
    internal var camcorderWithoutPlayer: Int = -1
        private set

    /** Last volume put on the player; the tests read it. */
    internal var appliedVolume: Float = -1f
        private set

    internal val isTicking: Boolean get() = tickerRunning

    /** Whether the sweep is still running behind the screen; the tests read it. */
    internal val isProbeRunning: Boolean get() = probeRunning

    /** Whether the sweep thread has started at all. */
    internal val hasProbeStarted: Boolean get() = probeStarted

    /** Whether the sweep has already answered. */
    internal val isProbeDone: Boolean get() = probeFinished.count == 0L

    internal fun meterNoteForTest(): String =
        if (::meterNote.isInitialized) meterNote.text.toString() else ""

    /** Asks for a take the way the Play button does, for a test. */
    internal fun togglePlayForTest() = togglePlay()

    /** Draws a count on the picture for a render test. */
    internal fun showCountdownForTest(value: Int) {
        countdown = value
        showCount(value)
    }

    /** Whether the countdown is running; the tests read it. */
    internal val isCountingForTest: Boolean get() = countdown > 0

    /** Whether the take's recorder is open and reading; the tests read it. */
    internal val isRecordingForTest: Boolean get() = recorderStarted

    /** Whether the idle meter is reading the microphone; the tests read it. */
    internal val isMeterRunningForTest: Boolean get() = meterRunner?.isRunning == true

    /** The meter's own words, which must be empty until there is a reading. */
    internal fun meterLabelForTest(): String =
        if (::meter.isInitialized) meter.labelText() else ""

    /** Where the held peak marker sits, 0 to 100; the tests read it. */
    internal fun meterPeakPercentForTest(): Int =
        if (::meter.isInitialized) meter.peakPercent() else -1

    private val microphonePermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            microphoneResult(granted)
        }

    /**
     * What the screen does with his answer to the microphone request.
     *
     * Named rather than left inside the result callback: a refusal has to say
     * why nothing can be recorded, and that is a state worth holding the screen
     * to rather than a line inside a lambda nobody can call.
     */
    internal fun microphoneResult(granted: Boolean) {
        refreshStatus()
        if (!granted) {
            statusText.text = "the microphone is not allowed, so a dub cannot be recorded"
        }
    }

    private fun dp(value: Float): Int = (value * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        openedAt = SystemClock.elapsedRealtime()
        val name = intent.getStringExtra(EXTRA_SOURCE)
        val file = if (name == null) null else File(RecordingStore.dir(this), name)
        if (file == null || !file.isFile) {
            finishWithError("that recording is not on this phone any more")
            return
        }
        source = file
        spool = DubSpool(DubSpool.newFile(cacheDir))
        textSizeSp = TeleprompterScript.textSize(this)
        widthPercent = TeleprompterScript.widthPercent(this)
        offsetX = TeleprompterScript.offsetX(this)
        offsetY = TeleprompterScript.offsetY(this)
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.BLACK)
            setPadding(dp(12f), dp(12f), dp(12f), dp(12f))
        }
        root.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            // One line, always. His header wrapped to "Dub" and the filename
            // on a second line at his font size; the filename ellipsizes in
            // the middle instead, which keeps the extension visible.
            addView(TextView(this@DubActivity).apply {
                text = "Dub ${file.name}"
                setTextColor(Color.WHITE)
                textSize = 16f
                maxLines = 1
                isSingleLine = true
                ellipsize = android.text.TextUtils.TruncateAt.MIDDLE
                setPadding(0, 0, 0, dp(8f))
            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            addView(TextView(this@DubActivity).apply {
                text = "bidik " + BuildConfig.VERSION_NAME
                setTextColor(Color.LTGRAY)
                textSize = 12f
                maxLines = 1
                setPadding(dp(8f), 0, 0, dp(8f))
            })
        })

        pictureBox = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        picture = TextureView(this)
        pictureBox.addView(
            picture,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )
        scriptScroll = ScrollView(this).apply {
            setBackgroundColor(0x99000000.toInt())
            setPadding(dp(10f), dp(8f), dp(10f), dp(8f))
            isFillViewport = false
        }
        promptText = TextView(this).apply {
            text = TeleprompterScript.get(this@DubActivity)
            setTextColor(Color.WHITE)
            textSize = textSizeSp
            setLineSpacing(dp(3f).toFloat(), 1f)
        }
        scriptScroll.addView(promptText)
        pictureBox.addView(
            scriptScroll,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT
            ).apply { gravity = Gravity.TOP or Gravity.START }
        )
        // Three, two, one, in the middle of the picture and big enough to read
        // at a glance. It exists so he is ready before the first word, and the
        // recorder is already listening by the time it shows one.
        countdownView = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = COUNTDOWN_TEXT_SP
            gravity = Gravity.CENTER
            setShadowLayer(dp(6f).toFloat(), 0f, 0f, Color.BLACK)
            visibility = View.GONE
        }
        pictureBox.addView(
            countdownView,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )
        pictureBox.addOnLayoutChangeListener { _, l, t, r, b, ol, ot, oright, obottom ->
            if (r - l != oright - ol || b - t != obottom - ot) {
                applyScriptLayout()
                applyVideoScale()
                // The new panel size only takes effect on the next layout
                // pass; ask for it so the first frame is already right.
                pictureBox.post {
                    applyScriptLayout()
                    applyVideoScale()
                }
            }
        }
        root.addView(
            pictureBox,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
        )

        timeText = TextView(this).apply {
            text = "0:00 / 0:00"
            setTextColor(Color.WHITE)
            setPadding(0, dp(6f), 0, dp(6f))
        }
        root.addView(timeText)

        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        playBtn = button().apply {
            text = "Play"
            setOnClickListener { togglePlay() }
        }
        saveBtn = button().apply {
            text = "Save dub"
            isEnabled = false
            setOnClickListener { saveDub() }
        }
        closeBtn = button().apply {
            text = "Close"
            setOnClickListener { finish() }
        }
        row.addView(playBtn, cell())
        row.addView(saveBtn, cell())
        row.addView(closeBtn, cell())
        root.addView(row)

        // The same script controls as the camera screen: the text, its
        // size, how wide the block is, the Left preset and hiding it.
        val scriptRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        scriptRow.addView(button().apply {
            text = "Script"
            setOnClickListener { editScript() }
        }, cell(1.4f))
        scriptRow.addView(button().apply {
            text = "A-"
            setOnClickListener { changeTextSize(up = false) }
        }, cell(0.8f))
        scriptRow.addView(button().apply {
            text = "A+"
            setOnClickListener { changeTextSize(up = true) }
        }, cell(0.8f))
        scriptRow.addView(button().apply {
            text = "Width"
            setOnClickListener { cycleWidth() }
        }, cell(1.2f))
        scriptRow.addView(button().apply {
            text = "Left"
            setOnClickListener { snapToLeft() }
        }, cell(1.0f))
        hideScriptBtn = button().apply {
            text = "Hide"
            setOnClickListener { toggleScript() }
        }
        scriptRow.addView(hideScriptBtn, cell(1.0f))
        root.addView(scriptRow)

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
                refreshStatus()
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
            setPadding(0, dp(8f), 0, 0)
        }
        root.addView(statusText)
        // The meter: what the microphone hears now, and during a take, what
        // the take is actually getting. Above the controls, so it is the last
        // thing his eye passes before he taps Record.
        meter = LevelMeterView(this)
        root.addView(meter, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8f).toInt() })
        meterNote = TextView(this).apply {
            text = "what the microphone hears now"
            setTextColor(0x99FFFFFF.toInt())
            textSize = 11f
        }
        root.addView(meterNote)
        root.addView(TextView(this).apply {
            text = "The old sound is muted while you record, so the speaker " +
                "stays out of the take. Turn on \"Hear the old sound\" with " +
                "headphones if you want it as a guide."
            setTextColor(Color.LTGRAY)
            textSize = 12f
            setPadding(0, dp(6f), 0, 0)
        })
        setContentView(root)

        scriptScroll.setOnTouchListener(dragScript)
        picture.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
            override fun onSurfaceTextureAvailable(
                surface: SurfaceTexture,
                width: Int,
                height: Int
            ) = pictureSurfaceReady()

            override fun onSurfaceTextureSizeChanged(
                surface: SurfaceTexture,
                width: Int,
                height: Int
            ) = pictureSurfaceReady()

            override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
                pictureSurfaceGone()
                return true
            }

            // Required by the listener; there is nothing to do for a frame that
            // has already been drawn by the player.
            override fun onSurfaceTextureUpdated(surface: SurfaceTexture) {}
        }
        readRotation(file)
        openPlayer(file)
        startTicker()
        refreshStatus()
        if (!microphoneGranted()) {
            microphonePermission.launch(Manifest.permission.RECORD_AUDIO)
        }
        // The sweep is not on the way in. It opens five sources and two
        // captures, which cost seconds on his phone, and it used to run right
        // here: the screen he tapped sat blank until it finished. It now
        // starts once the first frame is posted, on its own thread, and the
        // meter says it is still checking until it has an answer.
        meter.show(LevelMeter.checking())
        meterNote.text = CHECKING_NOTE
        // Set here, not inside the posted runnable: a take tapped in the first
        // moment after the screen appears must already see the sweep as
        // running, or it starts the recorder on top of it.
        probeRunning = true
        probeAbort = false
        root.post { startBackgroundProbe() }
    }

    // ---- picture -------------------------------------------------------

    /**
     * Reads the file's own rotation, or treats it as upright.
     *
     * Internal because a file whose metadata cannot be read is a state worth
     * holding the screen to: it must not crash, and it must draw the picture
     * the right way up rather than turning it by whatever the last file said.
     */
    internal fun readRotation(file: File) {
        val retriever = newRetriever()
        try {
            retriever.setDataSource(file.absolutePath)
            rotationDegrees = retriever.extractMetadata(
                MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION
            )?.toIntOrNull() ?: 0
        } catch (_: Exception) {
            rotationDegrees = 0
        } finally {
            try {
                retriever.release()
            } catch (_: Exception) {
            }
        }
    }

    /**
     * The take is ready: its length, its picture size, and everything that
     * depends on both.
     *
     * Its own method so the state it sets can be reached without a player that
     * prepares on its own schedule: a JVM's player is handed to it here the way
     * the platform hands it over on a phone.
     */
    internal fun onPlayerPrepared(preparedPlayer: MediaPlayer) {
        prepared = true
        durationMs = preparedPlayer.duration.toLong()
        videoWidth = preparedPlayer.videoWidth
        videoHeight = preparedPlayer.videoHeight
        preparedPlayer.isLooping = false
        applyPlayerVolume()
        attachPicture()
        applyVideoScale()
        refreshTime()
        refreshStatus()
    }

    /**
     * What the player says when the take is ready.
     *
     * A named listener rather than a lambda: the body it calls is already its own
     * method, and a wrapper nobody can name is a wrapper no test can hand a
     * player to.
     */
    internal val preparedListener = MediaPlayer.OnPreparedListener { onPlayerPrepared(it) }

    /**
     * What the player says when it finds the take's picture size. Named for the
     * same reason as the prepared listener: a wrapper no test can name is a
     * wrapper no test can hand a player to.
     */
    internal val videoSizeListener =
        MediaPlayer.OnVideoSizeChangedListener { _, width, height ->
            videoSizeReported(width, height)
        }

    /** What the player says when the picture reaches its end. */
    internal val completionListener =
        MediaPlayer.OnCompletionListener { onPictureEnded() }

    private fun openPlayer(file: File) {
        val mp = newPlayer()
        player = mp
        try {
            mp.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
                    .build()
            )
            mp.setOnPreparedListener(preparedListener)
            mp.setOnVideoSizeChangedListener(videoSizeListener)
            mp.setOnCompletionListener(completionListener)
            mp.setOnErrorListener { _, what, _ ->
                playerFailed(what)
                true
            }
            mp.setDataSource(file.absolutePath)
            mp.prepareAsync()
        } catch (e: Exception) {
            prepared = false
            openFailed = true
            statusText.text = "this recording could not be opened for dubbing"
            playBtn.isEnabled = false
        }
    }

    /**
     * The picture's surface is there, or has changed size: the player gets it
     * and the fit is applied again.
     *
     * Named rather than left inside the listener, so the state a phone reaches
     * when the surface arrives can be reached here too.
     */
    internal fun pictureSurfaceReady() {
        attachPicture()
        applyVideoScale()
    }

    /** The picture's surface has gone: the screen has nothing to draw into. */
    internal fun pictureSurfaceGone() {
        surfaceAttached = false
    }

    /** Hands the player the TextureView's surface; safe to call often. */
    private fun attachPicture() {
        val mp = player ?: return
        val texture = picture.surfaceTexture ?: return
        try {
            val surface = Surface(texture)
            mp.setSurface(surface)
            pictureSurface?.release()
            pictureSurface = surface
            surfaceAttached = true
        } catch (_: Exception) {
            surfaceAttached = false
        }
    }

    /**
     * The player the screen opens its recording in.
     *
     * A seam, the same shape as the muxer: the screen takes the player it is
     * handed and defaults to a real one. Prepare, the size report, the error
     * and the surface all hang off this object, and none of them can be driven
     * off a phone from a JVM without it.
     */
    internal var newPlayer: () -> MediaPlayer = { MediaPlayer() }

    /**
     * The recorder the take runs on.
     *
     * A seam, the same shape as the player: the screen takes the recorder it is
     * handed and defaults to the real one. A microphone that will not open is a
     * state he can reach, and the catch that tells him nothing was recorded is
     * the only place that says so.
     */
    /**
     * One measurement of a microphone source: source, milliseconds, sample rate
     * in, a peak out.
     *
     * A seam over [MicProbe.measure], the same shape as the player and the
     * recorder: whether the other source answers is the decision that moves a
     * take off a silent microphone, and a JVM has no microphone to answer.
     */
    internal var measureMic: (Int, Int, Int) -> Int = { source, ms, rate ->
        MicProbe.measure(source, ms, rate)
    }

    /**
     * Every input device the phone offers, as the lines the export keeps.
     *
     * A seam over [MicDeviceList.devices] and its detail, because a JVM has no
     * audio devices to list: the loop that records them would otherwise never
     * run anywhere but on his phone.
     */
    /**
     * The metadata retriever the screen reads the file's rotation with.
     *
     * A seam, the same shape as the player and the recorder: a file it cannot
     * parse, and a release that fails, are states a phone reaches and a JVM
     * cannot, and both are guarded here.
     */
    internal var newRetriever: () -> MediaMetadataRetriever = { MediaMetadataRetriever() }

    /**
     * Waiting for the sweep to let go of the microphone before a take starts.
     *
     * A seam over the wait, because the interrupt arm below it is a state a
     * phone reaches when the screen is torn down mid-wait, and a test thread
     * cannot be interrupted without taking the rest of the run with it.
     */
    internal var awaitProbe: () -> Boolean = {
        probeFinished.await(2, java.util.concurrent.TimeUnit.SECONDS)
    }

    internal var deviceDetails: (android.content.Context) -> List<String> = { context ->
        MicDeviceList.devices(context).map { MicDeviceProbe.deviceDetail(it) }
    }

    internal var newRecorder: (DubSpool, Int) -> DubRecorder = { spool, source ->
        DubRecorder(
            spool,
            isPlaying = { playing },
            // Through the screen's own seam, not a second copy of it: a test
            // that moves the player now moves what the recorder reads too.
            playerPositionMs = { positionSource() },
            limitMs = { durationMs },
            source = source,
            chooseSwitch = { from, peak -> otherSourceIfItAnswers(from, peak) }
        )
    }

    /** The last fit the screen applied to the picture; the tests read it. */
    internal var lastFitForTest: DubVideoFit.Fit? = null
        private set

    /** The player's size report, and what the screen does with it. */
    internal fun videoSizeReported(width: Int, height: Int) {
        videoWidth = width
        videoHeight = height
        applyVideoScale()
    }

    /** The player's failure report, and what the screen does with it. */
    internal fun playerFailed(what: Int) {
        prepared = false
        DiagLog.log(
            this, "dub", "play-failed",
            detail = "code=$what"
        )
        statusText.text = "this recording could not be played for dubbing"
        playBtn.isEnabled = false
    }

    /**
     * Fits the video inside the picture box without stretching it, and
     * turns it upright using the file's own rotation metadata. A
     * TextureView draws the decoded frame as-is, so both are the screen's
     * job; the arithmetic itself is [DubVideoFit].
     */
    private fun applyVideoScale() {
        val viewW = picture.width
        val viewH = picture.height
        val fit = DubVideoFit.fit(videoWidth, videoHeight, viewW, viewH, rotationDegrees) ?: return
        lastFitForTest = fit
        val matrix = Matrix()
        matrix.setScale(fit.scaleX, fit.scaleY, viewW / 2f, viewH / 2f)
        // Rotating by zero is the identity, so the turn is always applied
        // rather than branched on: the branch was a line no phone could reach
        // and nothing could test.
        matrix.postRotate(fit.rotationDegrees.toFloat(), viewW / 2f, viewH / 2f)
        picture.setTransform(matrix)
    }

    // ---- script --------------------------------------------------------

    private fun applyScriptLayout() {
        val boxW = pictureBox.width
        val boxH = pictureBox.height
        if (boxW <= 0 || boxH <= 0) return
        val width = TeleprompterLayout.widthPx(boxW, widthPercent)
        val height = TeleprompterLayout.overlayHeight(boxH)
        val clamped = TeleprompterLayout.clampOffset(offsetX, offsetY, width, height, boxW, boxH)
        offsetX = clamped.first
        offsetY = clamped.second
        scriptScroll.layoutParams = FrameLayout.LayoutParams(width, height).apply {
            leftMargin = offsetX
            topMargin = offsetY
            gravity = Gravity.TOP or Gravity.START
        }
        promptText.textSize = textSizeSp
        scriptScroll.visibility = if (scriptHidden) View.GONE else View.VISIBLE
        scriptScroll.requestLayout()
    }

    /**
     * What saving the script does, and the words it left on the picture.
     *
     * The dialog is only a way to type: the decision is here, so it can be
     * checked without a window. Save keeps the words, puts them on the picture,
     * brings the overlay back if he had hidden it, and starts the words at the
     * top - a Save that only wrote the preference would leave him reading the
     * old words.
     */
    internal fun scriptSaved(words: String): String {
        TeleprompterScript.set(this, words)
        promptText.text = words
        scriptHidden = false
        hideScriptBtn.text = "Hide"
        applyScriptLayout()
        scriptScroll.scrollTo(0, 0)
        return promptText.text.toString()
    }

    /**
     * The script editor, built but not shown.
     *
     * Built here rather than inside editScript so the dialog stays a real
     * dialog and can still be held to what it does: the field starts from the
     * words he has, and Save hands what he typed to scriptSaved. The caller
     * shows it, which is the one part a test cannot do for the activity.
     */
    internal fun scriptEditorDialog(): AlertDialog {
        val field = EditText(this).apply {
            setText(TeleprompterScript.get(this@DubActivity))
            setTextColor(Color.BLACK)
            setMinLines(4)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            setPadding(dp(12f), dp(8f), dp(12f), dp(8f))
        }
        return AlertDialog.Builder(this)
            .setTitle("script")
            .setView(field)
            .setPositiveButton("Save") { _, _ -> scriptSaved(field.text.toString()) }
            .setNegativeButton("Cancel", null)
            .create()
    }

    private fun editScript() {
        scriptEditorDialog().show()
    }

    private fun changeTextSize(up: Boolean) {
        textSizeSp = TeleprompterLayout.stepTextSize(textSizeSp, up)
        TeleprompterScript.setTextSize(this, textSizeSp)
        promptText.textSize = textSizeSp
        applyScriptLayout()
    }

    private fun cycleWidth() {
        widthPercent = TeleprompterLayout.nextWidthPercent(widthPercent)
        TeleprompterScript.setWidthPercent(this, widthPercent)
        applyScriptLayout()
    }

    /** Against the left edge, where the lens is and where he reads. */
    private fun snapToLeft() {
        offsetX = 0
        TeleprompterScript.setOffset(this, offsetX, offsetY)
        applyScriptLayout()
    }

    private fun toggleScript() {
        scriptHidden = !scriptHidden
        hideScriptBtn.text = if (scriptHidden) "Show" else "Hide"
        applyScriptLayout()
    }

    private val dragScript = View.OnTouchListener { _, event ->
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                dragStartX = event.rawX
                dragStartY = event.rawY
                dragBaseX = offsetX
                dragBaseY = offsetY
                dragging = false
                true
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = event.rawX - dragStartX
                val dy = event.rawY - dragStartY
                if (!dragging && hypot(dx, dy) > dp(DRAG_SLOP_DP)) dragging = true
                if (dragging) {
                    offsetX = dragBaseX + dx.toInt()
                    offsetY = dragBaseY + dy.toInt()
                    applyScriptLayout()
                }
                true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (dragging) {
                    TeleprompterScript.setOffset(this, offsetX, offsetY)
                    DiagLog.log(this, "dub", "script-moved")
                }
                dragging = false
                true
            }
            else -> false
        }
    }

    // ---- clock ---------------------------------------------------------

    private val tick = object : Runnable {
        override fun run() {
            if (!tickerRunning) return
            syncPanelSize()
            refreshTime()
            updateScriptScroll()
            ticker.postDelayed(this, TICK_MS)
        }
    }

    /**
     * Re-sizes the script panel when the picture box has changed size.
     *
     * A panel size only reaches the screen on the layout pass after it is
     * set, and the box is not known until it has been laid out once, so
     * the first frame can carry a panel sized from a box that was still
     * small. The ticker closes that gap within one tick instead of
     * leaving a short panel on screen.
     */
    private fun syncPanelSize() {
        if (pictureBox.width == lastBoxW && pictureBox.height == lastBoxH) return
        lastBoxW = pictureBox.width
        lastBoxH = pictureBox.height
        applyScriptLayout()
        applyVideoScale()
    }

    private fun startTicker() {
        if (tickerRunning) return
        tickerRunning = true
        ticker.post(tick)
    }

    private fun stopTicker() {
        tickerRunning = false
        ticker.removeCallbacksAndMessages(null)
    }

    /** One tick, for the tests: the panel size, the clock and the script. */
    internal fun tickForTest() {
        syncPanelSize()
        refreshTime()
        updateScriptScroll()
    }

    internal fun timeLabelForTest(): String = timeText.text.toString()

    internal fun scriptTextForTest(): String = promptText.text.toString()

    private fun refreshTime() {
        val position = positionSource()
        timeText.text = DubTimeline.label(position, durationMs)
        if (playing && position == 0L && !stalledReported &&
            SystemClock.elapsedRealtime() - playStartedAt > STALL_MS
        ) {
            stalledReported = true
            DiagLog.log(
                this, "dub", "stalled",
                detail = "surface=${if (surfaceAttached) "ok" else "none"} " +
                    "video=${videoWidth}x$videoHeight"
            )
            statusText.text = "the picture is not moving - the sound is still being recorded"
        }
    }

    private fun updateScriptScroll() {
        if (scriptHidden || promptText.height <= 0 || scriptScroll.height <= 0) return
        val offset = TeleprompterScript.scrollOffsetPxFor(
            promptText.height, scriptScroll.height, positionSource(), durationMs
        )
        if (scriptScroll.scrollY != offset) scriptScroll.scrollTo(0, offset)
    }

    // ---- recording and saving -----------------------------------------

    private fun microphoneGranted(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED

    /**
     * Puts the right volume on the player: silent while a take is being
     * recorded unless the guide track is asked for.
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
        // A screen whose player refused the recording keeps the reason on
        // screen: refreshStatus has nothing truer to say, and "opening the
        // recording..." over a disabled Play button is a screen that lies.
        if (openFailed) return
        if (!microphoneGranted()) {
            statusText.text = "the microphone is not allowed yet"
            playBtn.isEnabled = false
            return
        }
        // The take lives in the spool, not in the recorder object: the
        // recorder is deliberately thrown away when the picture ends, and
        // 0.1.29 read the frame count from it, so a take that had just
        // finished looked like no take at all and Save dub stayed grey.
        val take = spool
        val takeFrames = take?.frames ?: 0L
        // The line a finished take earns, built only when there is a take: the
        // frame count and the clock come from the same spool, so asking whether
        // there are frames and then asking that spool for a duration twice was
        // a second question with only one answer.
        val takeLine = take
            ?.takeIf { takeFrames > 0L }
            ?.let {
                "recorded ${DubTimeline.clock(it.durationMs)} - save it, " +
                    "or play again to redo a part"
            }
        playBtn.isEnabled = !saving && prepared
        saveBtn.isEnabled = !saving && takeFrames > 0L
        if (saving) return
        statusText.text = when {
            !prepared -> "opening the recording..."
            playing -> if (hearOldSound.isChecked) {
                "playing and recording your voice - the old sound is on as a guide"
            } else {
                "playing and recording your voice - the old sound is muted"
            }
            takeLine != null -> takeLine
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
        if (countdown > 0) return
        val tappedAt = SystemClock.elapsedRealtime()
        // The recorder opens first, before the count, so the microphone is
        // already listening when he says the first word. While the count runs
        // nothing is written: the spool is laid out on the player's clock, and
        // the player has not started.
        if (!recorderStarted && !startRecorder()) return
        DiagLog.log(
            this, "dub", "take_armed",
            ms = SystemClock.elapsedRealtime() - tappedAt
        )
        if (durationMs > 0 && mp.currentPosition >= durationMs - 50) {
            mp.seekTo(0)
        }
        attachPicture()
        countdown = COUNT_STEPS
        showCount(COUNT_STEPS)
        val started = scope.launch {
            while (countdown > 0) {
                delay(COUNT_STEP_MS)
                countdown--
                if (countdown > 0) {
                    showCount(countdown)
                } else {
                    countdownView.visibility = View.GONE
                    startPicture(mp, tappedAt)
                }
            }
        }
        countdownJob = started
        return
    }

    /** Draws one count on the picture. */
    private fun showCount(value: Int) {
        countdownView.text = value.toString()
        countdownView.visibility = View.VISIBLE
        statusText.text = "starting in $value"
        playBtn.isEnabled = false
    }

    /** Runs the picture, with the recorder already listening. */
    private fun startPicture(mp: MediaPlayer, tappedAt: Long) {
        playBtn.isEnabled = true
        try {
            mp.start()
        } catch (e: Exception) {
            statusText.text = "this recording could not be played"
            return
        }
        DiagLog.log(
            this, "dub", "take_start",
            ms = SystemClock.elapsedRealtime() - tappedAt
        )
        playing = true
        playStartedAt = SystemClock.elapsedRealtime()
        stalledReported = false
        playBtn.text = "Pause"
        applyPlayerVolume()
        DiagLog.log(
            this, "dub", "play",
            detail = "surface=${if (surfaceAttached) "ok" else "none"} " +
                "video=${videoWidth}x$videoHeight"
        )
        refreshStatus()
    }

    /**
     * The sweep, behind the screen. The ready line carries what the open cost
     * and probe_done carries what the sweep cost, so his next export has both
     * numbers instead of an impression.
     *
     * The idle meter waits for the sweep: both open the microphone, and a
     * measurement taken while another client holds it reads nothing.
     */
    private fun startBackgroundProbe() {
        DiagLog.log(this, "dub", "ready", ms = SystemClock.elapsedRealtime() - openedAt)
        if (probeAbort) {
            // A take asked for the microphone before the sweep began. It keeps
            // it: the sweep never opens a source, and there is nothing to abort.
            DiagLog.log(this, "dub", "probe_skipped")
            probeRunning = false
            probeFinished.countDown()
            return
        }
        probeStarted = true
        Thread({
            val started = SystemClock.elapsedRealtime()
            try {
                probeWithoutPlayer()
            } catch (e: Exception) {
                DiagLog.log(this, "dub", "failed", detail = "category=${DiagLog.errorCategory(e)}")
            } finally {
                // Written here, on the thread that held the microphone, so the
                // order in the export is the order on the phone. Written from
                // the UI thread it could land after a take had already
                // started, and his 09:07 export read as if the sweep were
                // still running when the recorder began.
                DiagLog.log(
                    this, "dub", "probe_done",
                    ms = SystemClock.elapsedRealtime() - started
                )
                probeRunning = false
                probeFinished.countDown()
                // Posted on the ticker's queue so onDestroy can take it back: a probe
                // that finishes after the screen is gone must not touch a dead screen.
                val done = Runnable {
                    if (!uiAlive || isFinishing || isDestroyed || recorderStarted) return@Runnable
                    startIdleMeter()
                }
                if (!probeAbort) ticker.post(done)
            }
        }, "dub-probe").start()
    }

    /**
     * Peak of both microphone sources with no player open. Cheap, silent,
     * and the other half of the comparison in [CaptureDiagnosis].
     */
    private fun probeWithoutPlayer() {
        if (probeAbort) return
        logRoute("mic_route_closed", 0)
        probeEverySource()
        if (probeAbort) return
        micWithoutPlayer = measureMic(
            android.media.MediaRecorder.AudioSource.MIC, 200, DubTimeline.SAMPLE_RATE
        )
        if (probeAbort) return
        camcorderWithoutPlayer = measureMic(
            android.media.MediaRecorder.AudioSource.CAMCORDER, 200, DubTimeline.SAMPLE_RATE
        )
        DiagLog.log(
            this, "dub", "mic_no_player",
            detail = CaptureDiagnosis.probeDetail(micWithoutPlayer, camcorderWithoutPlayer)
        )
    }

    /**
     * Every source the phone will open, measured one at a time, and every
     * input device it offers. This is the measurement that decides whether
     * the dub can record from a source that answers, or whether the phone's
     * AudioRecord path has to be given up for the camera's client.
     */
    private fun probeEverySource() {
        val rate = DubTimeline.SAMPLE_RATE
        val readings = ArrayList<MicDeviceProbe.Reading>()
        for (source in MicDeviceProbe.SOURCES) {
            // One source at a time, and a take asked for in between ends the
            // list: the recorder is the thing that matters.
            if (probeAbort) break
            readings.add(MicDeviceProbe.probe(source, 300, rate))
        }
        for (reading in readings) {
            DiagLog.log(this, "dub", "mic_source", detail = MicDeviceProbe.detail(reading))
        }
        DiagLog.log(this, "dub", "mic_source_verdict", detail = MicDeviceProbe.verdict(readings))
        for (detail in deviceDetails(this)) {
            DiagLog.log(this, "dub", "mic_input", detail = detail)
        }
    }

    /**
     * One reading of the input path: which device, what else is connected,
     * whether the system has the microphone muted, and the media volume. The
     * line is numbers and fixed names so the export keeps it.
     */
    /** Draws a reading on the meter for a render test. */
    internal fun showMeterForTest(peak: Int) = pushMeter(peak)

    /** Draws the open state on the meter for a render test: still checking. */
    internal fun showCheckingForTest() {
        meter.show(LevelMeter.checking())
        meterNote.text = CHECKING_NOTE
    }

    /** Shows a reading on the meter, holding the loudest moment. */
    private fun pushMeter(peak: Int) {
        val now = System.currentTimeMillis()
        if (takesHold(peak, meterHeld, now - meterHeldAt)) {
            meterHeld = peak
            meterHeldAt = now
        }
        meter.show(LevelMeter.state(peak, meterHeld, now - meterHeldAt))
    }

    /**
     * While nothing is being recorded the meter reads the microphone the way
     * the probe does, and says so underneath. During a take the bar comes
     * from the take itself, which is the only reading that cannot lie about
     * what is being written.
     */
    private fun startIdleMeter() {
        if (meterRunner?.isRunning == true) return
        // The sweep finishing must not put the idle meter back on top of a
        // take that started while it ran.
        if (recorderStarted) return
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) !=
            android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            meter.show(LevelMeter.checking())
            meterNote.text = "allow the microphone to see a level"
            return
        }
        meterNote.text = "what the microphone hears now"
        meterRunner = MicLevelRunner(
            android.media.MediaRecorder.AudioSource.MIC,
            DubTimeline.SAMPLE_RATE
        ) { state -> runOnUiThread { pushMeter(state.peak) } }.also { it.start() }
    }

    private fun stopIdleMeter() {
        meterRunner?.stop()
        meterRunner = null
    }

    private fun logRoute(event: String, selectedType: Int) {
        val snapshot = AudioRouteReader.snapshot(this, selectedType)
        DiagLog.log(this, "dub", event, detail = AudioRoute.detail(snapshot))
        DiagLog.log(this, "dub", event + "_verdict", detail = AudioRoute.verdict(snapshot))
    }

    private fun startRecorder(): Boolean {
        val spool = this.spool ?: return false
        // A take measures the microphone itself, and it cannot measure while
        // the sweep holds it. If he taps Record before the sweep answers,
        // wait for it here: the open is the part that had to be fast.
        if (probeRunning) {
            statusText.text = CHECKING_NOTE
            probeAbort = true
            if (probeStarted) {
                try {
                    awaitProbe()
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                }
            } else {
                // The sweep has not begun and cannot begin while this thread
                // holds the main looper, so the abort above is enough: the
                // posted runnable will see it and never open a source.
                probeRunning = false
                probeFinished.countDown()
            }
        }
        // The camera path has always measured both microphone sources before
        // recording, which is why it never ships a silent clip. The dub path
        // opened MIC and hoped: his take on 0.1.33 came back at the noise
        // floor (mic_peak=26 of 32767) with a phone whose camera mic measured
        // 2211 the same day. Measuring first, at the rate the dub records at,
        // and taking the source that answers, is the fix and the evidence in
        // one step.
        // The readings go through the screen's own measure seam, which defaults
        // to MicProbe.measure at the same 200 ms and the take's own rate: on a
        // phone this is the same call, and a test can hand in a microphone that
        // answers, which is what the silence warning below is for.
        val micPeak = measureMic(
            android.media.MediaRecorder.AudioSource.MIC, MIC_PROBE_MS, spool.sampleRate
        )
        val camcorderPeak = measureMic(
            android.media.MediaRecorder.AudioSource.CAMCORDER, MIC_PROBE_MS, spool.sampleRate
        )
        val readings = CaptureDiagnosis.Readings(
            micWithoutPlayer = micWithoutPlayer,
            camcorderWithoutPlayer = camcorderWithoutPlayer,
            micWithPlayer = micPeak,
            camcorderWithPlayer = camcorderPeak
        )
        DiagLog.log(this, "dub", "mic_conditions", detail = CaptureDiagnosis.detail(readings))
        DiagLog.log(this, "dub", "mic_verdict", detail = CaptureDiagnosis.verdict(readings))
        // CAMCORDER first, on every phone, until something says otherwise. On
        // his A24 the two sources are not interchangeable: his camera app
        // records his voice through CAMCORDER while Voice Recorder and this
        // app, both on MIC, come back as room tone, and his own export read
        // MIC 21 against CAMCORDER 766 in the same instant. A bar for "alive"
        // cannot fix that, because room tone is alive; only the source can.
        // The take moves to MIC on its own if CAMCORDER turns out to be the
        // silent one, and only if MIC answers.
        val source = android.media.MediaRecorder.AudioSource.CAMCORDER
        val sourceName = "camcorder"
        val reason = "camcorder"
        DiagLog.log(
            this, "dub", "mic_probe",
            detail = "mic_peak=$micPeak camcorder_peak=$camcorderPeak source=$sourceName"
        )
        DiagLog.log(
            this, "dub", "mic_source_choice",
            detail = "source=$sourceName($source) reason=$reason($camcorderPeak)"
        )
        val recorder = newRecorder(spool, source)
        return try {
            recorder.prepare()
            recorder.start()
            this.recorder = recorder
            recorderStarted = true
            if (!MicProbe.hasSignal(maxOf(micPeak, camcorderPeak))) {
                // Both sources delivered nothing: say so now rather than
                // letting him dub into a quiet file and find out afterwards.
                statusText.text = "the microphone is delivering silence - check the phone's mic " +
                    "and that no other app is using it"
            }
            logRoute("mic_route_recording", recorder.routedType())
            stopIdleMeter()
            meterNote.text = "the take, live"
            recorder.onLevel = { level -> runOnUiThread { pushMeter(level) } }
            applyPlayerVolume()
            DiagLog.log(this, "dub", "start", detail = "ms=$durationMs")
            true
        } catch (e: Exception) {
            DiagLog.log(this, "dub", "failed", detail = "category=${DiagLog.errorCategory(e)}")
            statusText.text = "the microphone could not start, so nothing was recorded"
            false
        }
    }

    /**
     * Called from the capture thread with the microphone released: measures
     * the other source and answers it when it carries signal. Logged with
     * both readings, because a switch nobody can see is a switch nobody can
     * trust.
     */
    internal fun otherSourceIfItAnswers(from: Int, silentPeak: Int): Int? {
        val other = MicProbe.otherSource(from)
        val rate = spool?.sampleRate ?: DubTimeline.SAMPLE_RATE
        val answered = measureMic(other, 250, rate)
        val fromName = if (from == android.media.MediaRecorder.AudioSource.CAMCORDER) "camcorder" else "mic"
        val toName = if (other == android.media.MediaRecorder.AudioSource.CAMCORDER) "camcorder" else "mic"
        // The take's own peak, handed over by the recorder that measured it. It
        // used to be read back off the activity's recorder field from the capture
        // thread, which is null for a moment when the take is stopping - so the
        // same code measured a different number of instructions depending on when
        // that thread got there.
        val silent = silentPeak
        if (MicProbe.switchTarget(from, answered) == null) {
            DiagLog.log(
                this, "dub", "mic_switch_refused",
                detail = "from=$fromName($from) to=$toName($other) silent_peak=$silent answered=$answered"
            )
            return null
        }
        DiagLog.log(
            this, "dub", "mic_source_switch",
            detail = "from=$fromName($from) to=$toName($other) silent_peak=$silent answered=$answered"
        )
        return other
    }

    /**
     * Says a take captured almost nothing, with the reading behind it. Called
     * after the status line has been refreshed, so the refresh cannot wipe it.
     */
    private fun announceSilentTake(peak: Int) {
        val message = silentTakeMessage(peak) ?: return
        statusText.text = message
        meterNote.text = "the take was silent"
        DiagLog.log(this, "dub", "take_silent", detail = "mic_peak=$peak")
    }

    private fun stopRecorder() {
        val recorder = this.recorder ?: return
        recorder.onLevel = null
        val frames = recorder.stop()
        // After the take's own record is closed, never before: two records on
        // the same microphone is what made the meter and the take disagree.
        startIdleMeter()
        lastTakePeak = recorder.micPeak
        this.recorder = null
        recorderStarted = false
        applyPlayerVolume()
        // The take's spool is non-null in here by construction: onCreate assigns
        // it before any player or recorder exists, saveDub returns before
        // calling this when it is absent, and onDestroy resets and releases the
        // player before it clears the spool - a released MediaPlayer delivers no
        // completion, so the picture-end path cannot arrive afterwards either.
        // The elvis arms that guarded these reads had no state to catch.
        val take = spool!!
        val spoolPeak = spool?.let { runCatching { DubMuxer.spoolPeak(it) }.getOrNull() } ?: 0.0
        val spoolPeakLevel = (spoolPeak * Short.MAX_VALUE).toInt()
        DiagLog.log(
            this, "dub", "stop",
            detail = "ms=${take.durationMs} frames=$frames " +
                "resync=${recorder.resyncs} pos=${positionSource()}"
        )
        // Two numbers that settle a quiet take in one look: what the
        // microphone handed over, and what the spool ended up holding.
        DiagLog.log(
            this, "dub", "levels",
            detail = CaptureDiagnosis.levelsDetail(
                recorder.micPeak, spoolPeakLevel, take.frames, frames,
                recorder.loudChunks, recorder.chunks
            )
        )
        // A silent take he knows about costs a retry. A silent file he finds
        // out about afterwards costs his morning.
        announceSilentTake(recorder.micPeak)
    }

    /**
     * The picture reached its end. The take stays in the spool and stays
     * savable; only the recorder object goes away, because its buffer is
     * no longer needed.
     */
    private fun onPictureEnded() {
        playing = false
        playBtn.text = "Play"
        // Only a take that actually ran can have captured nothing: with no
        // take, the line must still say the spool is there to be saved.
        val hadTake = recorderStarted
        if (recorderStarted) stopRecorder()
        refreshStatus()
        // After the refresh: a silent take has to say so on the line he reads
        // before he saves or exports it.
        if (hadTake) announceSilentTake(lastTakePeak)
        DiagLog.log(
            this, "dub", "ended",
            detail = "frames=${spool!!.frames} pos=${positionSource()}"
        )
    }

    /** The spool holding this take; the tests put a take in it. */
    internal fun spoolForTest(): DubSpool? = spool

    /**
     * The take's own microphone route, read on demand. The route used to be
     * covered only as a side effect of arming a take, so a run where the
     * looper drained differently lost the line without losing the test
     * (DubRecorder.kt:88 was covered in run 50652287303 and not in
     * 50653652587). A test that asserts it is coverage with evidence.
     */
    internal fun recorderRouteForTest(): Int = recorder?.routedType() ?: 0

    /** How many chunks the take has read: the evidence a test needs that the
     *  recorder has actually run, instead of sleeping and hoping it has. */
    internal fun recorderChunksForTest(): Int = recorder?.chunks ?: 0

    /** What the player does when the picture ends, for the tests. */
    internal fun pictureEndedForTest() = onPictureEnded()

    internal fun statusTextForTest(): String = statusText.text.toString()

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
                val result = dubMuxer(
                    source, spool, target, boostVoice.isChecked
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
        // A countdown belongs to the screen it was started on: cancelled here,
        // not left to finish behind another app.
        countdownJob?.cancel()
        countdownJob = null
        countdown = 0
        if (::countdownView.isInitialized) countdownView.visibility = View.GONE
        if (::playBtn.isInitialized) playBtn.isEnabled = true
        if (playing) {
            try {
                player?.pause()
            } catch (_: Exception) {
            }
            playing = false
            playBtn.text = "Play"
        }
        stopTicker()
        // The meter opens the microphone for 300 ms at a time. Left running
        // when the screen goes away, it takes the microphone away from
        // whatever he is using instead, which is how a voice memo can come
        // back as room tone.
        stopIdleMeter()
    }

    override fun onResume() {
        super.onResume()
        // A screen that closed on the way in - the recording is gone, so there
        // is nothing to dub - has no views to tick or meters to start. Without
        // this the resume path reaches a lateinit field that was never built.
        if (!::meterNote.isInitialized) return
        startTicker()
        if (!recorderStarted) startIdleMeter()
    }

    override fun onDestroy() {
        super.onDestroy()
        uiAlive = false
        probeAbort = true
        stopIdleMeter()
        stopTicker()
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
        try {
            pictureSurface?.release()
        } catch (_: Exception) {
        }
        pictureSurface = null
        spool?.delete()
        spool = null
        scope.cancel()
    }
}
