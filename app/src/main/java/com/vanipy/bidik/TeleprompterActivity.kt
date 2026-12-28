package com.vanipy.bidik

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.SurfaceTexture
import android.graphics.drawable.GradientDrawable
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.media.MediaRecorder
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.text.InputType
import android.view.Gravity
import android.view.MotionEvent
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import java.io.File

/**
 * Camera mode: one 20-second clip from the front camera with the script
 * drawn over the preview, so a short piece to camera can be recorded
 * without looking away from the lens or memorising the words.
 *
 * What it does, and nothing else: front camera (back camera only when a
 * phone has no front one), a three-second countdown, a hard stop at 20
 * seconds, and the clip saved into the same local recordings folder the
 * screen recorder uses - so it shows up in the main list with the same
 * Trim, View, Share and Delete actions. Nothing is uploaded and no
 * permission beyond the camera and the microphone is asked for.
 *
 * The script is typed or pasted on this screen and kept in preferences.
 * While recording it scrolls itself, paced to the 20 seconds: see
 * [TeleprompterScript].
 */
class TeleprompterActivity : AppCompatActivity() {

    private var previewView: SurfaceView? = null
    private lateinit var promptScroll: ScrollView
    private lateinit var promptText: TextView
    private lateinit var countdownText: TextView
    private lateinit var scriptField: EditText
    private lateinit var statusLine: TextView
    private lateinit var startBtn: Button
    private lateinit var stopBtn: Button
    private lateinit var soundBtn: Button
    private lateinit var formatBtn: Button
    private lateinit var micTestBtn: Button
    private lateinit var micMeter: ProgressBar
    private lateinit var panel: LinearLayout
    private lateinit var editBtn: Button
    private lateinit var hideBtn: Button
    private lateinit var hintText: TextView
    private lateinit var recBadge: TextView
    private lateinit var widthBtn: Button
    private lateinit var leftBtn: Button
    private var editing = false
    private var controlsHidden = false
    private lateinit var meter: LevelMeterView
    private lateinit var meterNote: TextView
    private var meterRunner: MicLevelRunner? = null
    private var meterHeld = 0
    private var meterHeldAt = 0L
    private var overlayOffsetX = 0
    private var overlayOffsetY = 0
    private var textSizeSp = 26f
    private var clipMs = TeleprompterScript.CLIP_MS
    private lateinit var clipBtn: Button
    private var widthPercent = 100
    private var counting = false
    private var dragged = false
    private var touchSlop = 0
    private var dragStartX = 0f
    private var dragStartY = 0f
    private var dragBaseX = 0
    private var dragBaseY = 0
    private lateinit var progress: ProgressBar

    private val main = Handler(Looper.getMainLooper())
    private var cameraThread: HandlerThread? = null
    private var cameraHandler: Handler? = null
    private var camera: CameraDevice? = null
    private var session: SessionHandle? = null
    private var recorder: MediaRecorder? = null
    private var output: File? = null
    private var chosen: CameraSizes.Size? = null
    private var sensorOrientation = 90
    private var frontFacing = true
    private var formatHorizontal = true
    private var recording = false
    private var stopping = false
    private var startedAt = 0L
    private var micTestThread: Thread? = null

    private val permissions =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
            onCameraPermissionAnswer(result[Manifest.permission.CAMERA] == true)
        }

    /**
     * What the permission dialog's answer means here: the camera is opened when
     * it was allowed, and when it was not the screen says what is missing - but
     * only if the system still says no, because an answer also arrives for the
     * microphone alone (Allow sound) on a phone that already has the camera.
     * The sound line is refreshed either way.
     *
     * The answer itself can only be delivered by Android's own dialog, so the
     * body is a method a test calls with each answer rather than a lambda only
     * the system can reach.
     */
    internal fun onCameraPermissionAnswer(cameraAllowed: Boolean) {
        // The sound line is refreshed first, not last: it writes the status
        // line whenever nothing is recording, so refreshing it afterwards hid
        // what this answer has to say ("bidik needs the camera to record this
        // clip", or the camera's own failure) before it could be read.
        refreshSoundState()
        if (cameraAllowed) {
            openCamera()
        } else if (!cameraGrantedNow()) {
            statusLine.text = "bidik needs the camera to record this clip"
            DiagLog.log(this, "camera", "permission_denied")
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        formatHorizontal = TeleprompterScript.isHorizontal(this)
        val preview = buildScreen()
        clipMs = TeleprompterScript.clipMs(this)
        progress.max = clipMs.toInt()
        applyFormat(formatHorizontal, save = false)
        TeleprompterScript.get(this).let { saved ->
            scriptField.setText(saved)
            promptText.text = if (saved.isBlank()) EMPTY_SCRIPT else saved
        }
        preview.holder.addCallback(object : SurfaceHolder.Callback {
            override fun surfaceCreated(holder: SurfaceHolder) {
                if (camera == null) openCamera()
            }

            override fun surfaceChanged(holder: SurfaceHolder, format: Int, w: Int, h: Int) {}

            override fun surfaceDestroyed(holder: SurfaceHolder) {
                // The preview surface is gone: a recording on it cannot
                // continue, so it is finished and saved rather than lost.
                stopRecording()
                closeCamera()
            }
        })
        ensurePermissions()
        refreshSoundState()
        DiagLog.log(this, "camera", "open")
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    /**
     * The one button style on this screen: a label sits on one line and
     * scales down to fit its cell, and it never wraps.
     *
     * His report, with screenshots: "these buttons look ugly as tall ones",
     * then "also ugly here". The labels were wrapping - TEST MIC as
     * TE/ST/MI/C, W40 as W4/0, and 10S in the clip dialog as a column of
     * 1/0/S - because every button takes an equal share of its row and its
     * text was free to wrap into that narrow cell. The row's height was
     * then set by the worst-wrapped label. Four dp of side padding gives
     * the text the room to scale into instead of wrapping.
     */
    private fun button(): Button = Button(this).apply {
        // His phone draws these labels in capitals, whatever this host's theme
        // says, so the caps are set here rather than left to the theme: a
        // render that disagrees with his screen is worse than no render.
        isAllCaps = true
        maxLines = 1
        isSingleLine = true
        // Two dp of side padding, not four: this row carries seven cells at
        // 411 dp, and four dp left "Test mic" clipping to "Test mi" in the
        // render. The floor is low enough that a long label shrinks instead
        // of truncating, and ellipsis is off so it cannot truncate at all.
        setPadding(dp(2), paddingTop, dp(2), paddingBottom)
        setAutoSizeTextTypeUniformWithConfiguration(
            6, 14, 1, android.util.TypedValue.COMPLEX_UNIT_SP
        )
        ellipsize = null
        gravity = Gravity.CENTER
    }

    internal fun cameraGrantedNow(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED

    /**
     * Read from the system every time, never from a flag captured earlier.
     * The 0.1.18 bug: the microphone state was only ever learned from the
     * permission dialog's callback, and that dialog was only opened when
     * the camera was still missing - so a phone that had already allowed
     * the camera recorded a clip with no audio track at all.
     */
    internal fun micGrantedNow(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED

    /** Ask for whatever is still missing - camera and microphone both. */
    private fun ensurePermissions() {
        val missing = ArrayList<String>(2)
        if (!cameraGrantedNow()) missing.add(Manifest.permission.CAMERA)
        if (!micGrantedNow()) missing.add(Manifest.permission.RECORD_AUDIO)
        if (missing.isNotEmpty()) permissions.launch(missing.toTypedArray())
    }

    /**
     * Says whether this clip will have sound, and keeps a way to fix it on
     * screen: when the microphone is not allowed, the Allow sound button is
     * shown rather than leaving a silent clip to be discovered afterwards.
     */
    internal fun refreshSoundState() {
        if (!::soundBtn.isInitialized) return
        val mic = micGrantedNow()
        soundBtn.visibility = if (mic) View.GONE else View.VISIBLE
        if (recording) return
        statusLine.text = if (mic) {
            "ready - the clip stops itself at ${clipMs / 1000} seconds"
        } else {
            "sound is off - tap Allow sound to record the microphone"
        }
    }

    /** Horizontal is the default: a clip meant for someone else is wide. */
    internal fun applyFormat(horizontal: Boolean, save: Boolean) {
        formatHorizontal = horizontal
        if (save) TeleprompterScript.setHorizontal(this, horizontal)
        requestedOrientation = if (horizontal) {
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        } else {
            ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        }
        formatBtn.text = if (horizontal) "16:9" else "9:16"
        panel.post { applyOverlayGeometry() }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        panel.post { applyOverlayGeometry() }
        chosen?.let { applyPreviewShape(it) }
    }

    private fun displayRotationDegrees(): Int {
        @Suppress("DEPRECATION")
        return when (windowManager.defaultDisplay.rotation) {
            Surface.ROTATION_90 -> 90
            Surface.ROTATION_180 -> 180
            Surface.ROTATION_270 -> 270
            else -> 0
        }
    }

    private fun buildScreen(): SurfaceView {
        val preview = SurfaceView(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            ).apply { gravity = Gravity.CENTER }
        }
        previewView = preview
        textSizeSp = TeleprompterScript.textSize(this)
        widthPercent = TeleprompterScript.widthPercent(this)
        touchSlop = android.view.ViewConfiguration.get(this).scaledTouchSlop
        overlayOffsetX = TeleprompterScript.offsetX(this)
        overlayOffsetY = TeleprompterScript.offsetY(this)
        editing = TeleprompterScript.get(this).isBlank()
        promptText = TextView(this).apply {
            textSize = textSizeSp
            setTextColor(Color.WHITE)
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setLineSpacing(dp(8).toFloat(), 1f)
            gravity = Gravity.CENTER
            setPadding(dp(16), dp(12), dp(16), dp(12))
            // Shadow as well as the panel behind it: the text has to stay
            // readable over a bright window and a dark room alike.
            setShadowLayer(6f, 0f, 2f, Color.BLACK)
        }
        promptScroll = ScrollView(this).apply {
            addView(promptText)
            isVerticalScrollBarEnabled = false
            isClickable = false
            isFocusable = false
            background = GradientDrawable().apply {
                setColor(0x99000000.toInt())
                cornerRadius = dp(16).toFloat()
            }
        }
        countdownText = TextView(this).apply {
            textSize = TeleprompterLayout.COUNTDOWN_TEXT_SP
            setTextColor(Color.WHITE)
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setShadowLayer(12f, 0f, 4f, Color.BLACK)
            gravity = Gravity.CENTER
            // A dark pill behind the numeral: white on a bright ceiling was
            // one of the ways the countdown got missed.
            setPadding(dp(24), dp(4), dp(24), dp(4))
            background = GradientDrawable().apply {
                setColor(0xCC000000.toInt())
                cornerRadius = dp(24).toFloat()
            }
            visibility = View.GONE
        }
        statusLine = TextView(this).apply {
            textSize = 14f
            setTextColor(Color.WHITE)
            text = "ready - the clip stops itself at ${clipMs / 1000} seconds"
        }
        progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = clipMs.toInt()
            progress = 0
        }
        scriptField = EditText(this).apply {
            hint = "type or paste the script here"
            setHintTextColor(0x99FFFFFF.toInt())
            setTextColor(Color.WHITE)
            inputType = InputType.TYPE_CLASS_TEXT or
                InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            minLines = 3
            maxLines = 4
            gravity = Gravity.TOP or Gravity.START
            addTextChangedListener(object : android.text.TextWatcher {
                override fun afterTextChanged(s: android.text.Editable) {
                    val text = s.toString()
                    TeleprompterScript.set(this@TeleprompterActivity, text)
                    promptText.text = if (text.isBlank()) EMPTY_SCRIPT else text
                    if (!recording) promptScroll.scrollTo(0, 0)
                }

                override fun beforeTextChanged(
                    s: CharSequence?, start: Int, count: Int, after: Int
                ) {}

                override fun onTextChanged(
                    s: CharSequence?, start: Int, before: Int, count: Int
                ) {}
            })
        }
        startBtn = button().apply {
            text = "Record"
            val accent = android.util.TypedValue().also {
                theme.resolveAttribute(androidx.appcompat.R.attr.colorAccent, it, true)
            }.data
            setBackgroundColor(accent)
            setTextColor(Color.WHITE)
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setOnClickListener { beginCountdown() }
        }
        stopBtn = button().apply {
            text = "Stop"
            visibility = View.GONE
            setOnClickListener { stopRecording() }
        }
        val backBtn = button().apply {
            // The same arrow the screen recording screen uses, so the two
            // screens match: a left arrow, not the word.
            text = "\u2190"
            contentDescription = "Back to the clips"
            setOnClickListener { finish() }
        }
        soundBtn = button().apply {
            text = "Allow sound"
            visibility = View.GONE
            setOnClickListener {
                permissions.launch(arrayOf(Manifest.permission.RECORD_AUDIO))
            }
        }
        formatBtn = button().apply {
            setOnClickListener { applyFormat(!formatHorizontal, save = true) }
        }
        micTestBtn = button().apply {
            text = "Test mic"
            setOnClickListener { startMicTest() }
        }
        micMeter = ProgressBar(
            this, null, android.R.attr.progressBarStyleHorizontal
        ).apply {
            max = 100
            progress = 0
            visibility = View.GONE
        }
        editBtn = button().apply {
            text = "Script"
            setOnClickListener { setEditing(!editing) }
        }
        hideBtn = button().apply {
            text = "Hide"
            setOnClickListener { hideControls() }
        }
        widthBtn = button().apply {
            setOnClickListener { cycleWidth() }
        }
        leftBtn = button().apply {
            text = "Left"
            setOnClickListener { snapToLeft() }
        }
        val sizeDownBtn = button().apply {
            text = "A-"
            setOnClickListener { changeTextSize(up = false) }
        }
        val sizeUpBtn = button().apply {
            text = "A+"
            setOnClickListener { changeTextSize(up = true) }
        }
        val optionsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            // Weights follow label length. "Test mic" and "Allow sound" need
            // the most room; A- and A+ need the least. With seven cells at
            // 411 dp an equal share left "Test mic" flush against its own
            // left edge, which is what he saw.
            addView(soundBtn, cell(1.6f))
            // Test mic was 3.4 dp inside its cell next to Done at his text
            // scale, which reads as cramped. It takes the share from A-,
            // which had the most room to spare.
            addView(micTestBtn, cell(1.7f))
            addView(editBtn, cell(1.1f))
            addView(sizeDownBtn, cell(0.8f))
            addView(sizeUpBtn, cell(0.9f))
            addView(widthBtn, cell(1.3f))
            addView(leftBtn, cell(1.1f))
            addView(formatBtn, cell(1.1f))
        }
        clipBtn = button().apply {
            text = "Clip " + TeleprompterScript.clipLabel(clipMs)
            setOnClickListener { showClipLengthDialog() }
        }
        val buttonRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            // Back first, then the record control, then the clip length and
            // Hide - the order he asked for. Record keeps the accent colour
            // and the widest cell, so it still reads as the primary.
            addView(backBtn, cell(0.8f))
            addView(startBtn, cell(1.5f))
            addView(stopBtn, cell(1.5f))
            addView(clipBtn, cell(1.5f))
            addView(hideBtn, cell(1.0f))
        }
        // The status line and the build he is running share one row, the
        // same way the home screen's title does.
        val statusRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(statusLine, LinearLayout.LayoutParams(0, -2, 1f))
            addView(TextView(this@TeleprompterActivity).apply {
                text = "bidik " + BuildConfig.VERSION_NAME
                textSize = 12f
                setTextColor(0xCCFFFFFF.toInt())
                setPadding(dp(8), 0, 0, 0)
            })
        }
        panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(8), dp(12), dp(10))
            background = GradientDrawable().apply { setColor(0xCC000000.toInt()) }
            addView(statusRow)
            // The meter sits above the controls: what the microphone hears
            // now, before a clip is started. It stops when the take begins,
            // because the camera records through MediaRecorder and gives the
            // app no samples to show - and a bar frozen at an old reading
            // would be worse than no bar.
            meter = LevelMeterView(this@TeleprompterActivity)
            addView(meter, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
            meterNote = TextView(this@TeleprompterActivity).apply {
                text = "what the microphone hears now"
                setTextColor(0x99FFFFFF.toInt())
                textSize = 11f
            }
            addView(meterNote)
            addView(progress)
            addView(scriptField)
            addView(micMeter)
            addView(optionsRow)
            addView(buttonRow)
        }
        recBadge = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 16f
            setPadding(dp(10), dp(4), dp(10), dp(4))
            background = GradientDrawable().apply {
                setColor(0xCC000000.toInt())
                cornerRadius = dp(10).toFloat()
            }
            visibility = View.GONE
        }
        hintText = TextView(this).apply {
            text = "tap to record - hold the picture to show the controls"
            setTextColor(Color.WHITE)
            textSize = 14f
            setPadding(dp(12), dp(6), dp(12), dp(6))
            background = GradientDrawable().apply {
                setColor(0x99000000.toInt())
                cornerRadius = dp(12).toFloat()
            }
            visibility = View.GONE
        }
        val root = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
            addView(preview)
            // Placed by applyOverlayGeometry once the panel has been measured:
            // its height is the space free above the panel, never a fixed
            // share of the screen.
            addView(promptScroll, FrameLayout.LayoutParams(dp(240), dp(120)).apply {
                gravity = Gravity.TOP or Gravity.START
                leftMargin = dp(12)
                topMargin = dp(12)
            })
            // Near the left edge, where he looks at the lens.
            addView(countdownText, FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                leftMargin = dp(24)
                topMargin = dp(12)
            })
            addView(recBadge, FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                gravity = Gravity.TOP or Gravity.END
                topMargin = dp(12)
                rightMargin = dp(12)
            })
            addView(hintText, FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                topMargin = dp(12)
            })
            addView(panel, FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT
            ).apply { gravity = Gravity.BOTTOM })
        }
        setContentView(root)
        startIdleMeter()
        panel.addOnLayoutChangeListener { _, _, top, _, _, _, _, _, _ ->
            if (top > 0) applyOverlayGeometry(top)
        }
        preview.setOnClickListener { onPreviewTap() }
        preview.setOnLongClickListener {
            showControls()
            true
        }
        promptScroll.setOnTouchListener(dragOverlay)
        updateWidthLabel()
        setEditing(editing)
        return preview
    }

    /**
     * One cell of a button row. [weight] is how much of the row's width it
     * takes: a label that needs room gets more, a two-character one gets less,
     * so every label keeps visible space on both sides instead of one of them
     * running edge to edge.
     */
    private fun cell(weight: Float = 1f) =
        LinearLayout.LayoutParams(0, dp(CELL_HEIGHT_DP), weight)

    /**
     * One mode at a time: while the script is edited the field shows and the
     * overlay is hidden; otherwise the overlay shows and the field is hidden.
     * 0.1.20 showed both at once, which drew the script twice on top of
     * itself.
     */
    internal fun setEditing(edit: Boolean) {
        if (!::scriptField.isInitialized) return
        editing = edit
        scriptField.visibility = if (edit) View.VISIBLE else View.GONE
        promptScroll.visibility = if (edit) View.GONE else View.VISIBLE
        editBtn.text = if (edit) "Done" else "Script"
        panel.post { applyOverlayGeometry() }
    }

    /** A- and A+: the overlay's text size, kept for the next clip. */
    internal fun changeTextSize(up: Boolean) {
        textSizeSp = TeleprompterLayout.stepTextSize(textSizeSp, up)
        promptText.textSize = textSizeSp
        TeleprompterScript.setTextSize(this, textSizeSp)
    }

    /** Draws a reading on the meter for a render test. */
    internal fun showMeterForTest(peak: Int) = pushMeter(peak)

    /** The meter's words, for a render test. */
    internal fun meterNoteForTest(): String = if (::meterNote.isInitialized) meterNote.text.toString() else ""

    /** Whether the idle meter is reading the microphone; the tests read it. */
    internal val isMeterRunningForTest: Boolean get() = meterRunner?.isRunning == true

    /** Shows a reading on the meter, holding the loudest moment. */
    private fun pushMeter(peak: Int) {
        val now = System.currentTimeMillis()
        if (peak >= meterHeld || now - meterHeldAt > LevelMeter.PEAK_HOLD_MS) {
            meterHeld = peak
            meterHeldAt = now
        }
        meter.show(LevelMeter.state(peak, meterHeld, now - meterHeldAt))
    }

    /** The pre-record check: the microphone as it is right now. */
    private fun startIdleMeter() {
        if (meterRunner?.isRunning == true) return
        if (!micGrantedNow()) {
            meterNote.text = "allow the microphone to see a level"
            return
        }
        meterNote.text = "what the microphone hears now"
        meterRunner = MicLevelRunner(
            android.media.MediaRecorder.AudioSource.MIC, MicProbe.SAMPLE_RATE
        ) { state -> main.post { pushMeter(state.peak) } }.also { it.start() }
    }

    /**
     * Stops the check when a take starts, and says why, rather than leaving a
     * bar that looks live and is not.
     */
    private fun stopIdleMeter(reason: String) {
        meterRunner?.stop()
        meterRunner = null
        meterNote.text = reason
        meter.show(LevelMeter.state(0, 0, Long.MAX_VALUE))
    }

    private fun hideControls() {
        controlsHidden = true
        panel.visibility = View.GONE
        hintText.visibility = View.VISIBLE
        main.postDelayed({ hintText.visibility = View.GONE }, 2500L)
        panel.post { applyOverlayGeometry() }
    }

    internal fun controlsAreHidden(): Boolean = controlsHidden

    internal fun showControls() {
        controlsHidden = false
        panel.visibility = View.VISIBLE
        hintText.visibility = View.GONE
        panel.post { applyOverlayGeometry() }
    }

    /**
     * Places the overlay in the space above the panel and keeps it there: the
     * height follows the free space, and a drag is clamped so the script can
     * never be pushed under the controls or off the screen.
     */
    private fun applyOverlayGeometry(
        panelTop: Int = if (::panel.isInitialized) panel.top else 0
    ) {
        if (!::promptScroll.isInitialized) return
        val dm = resources.displayMetrics
        // The fit itself is arithmetic and lives in TeleprompterLayout; the
        // screen hands over its numbers and applies the answer.
        val box = TeleprompterLayout.overlayBox(
            screenWidthPx = dm.widthPixels,
            screenHeightPx = dm.heightPixels,
            panelTopPx = panelTop,
            controlsHidden = controlsHidden,
            marginPx = dp(12),
            gapPx = dp(8),
            minBlockPx = dp(72),
            minFreeWidthPx = dp(120),
            widthPercent = widthPercent,
            offsetX = overlayOffsetX,
            offsetY = overlayOffsetY
        )
        promptScroll.layoutParams = FrameLayout.LayoutParams(box.width, box.height).apply {
            gravity = Gravity.TOP or Gravity.START
            leftMargin = box.left
            topMargin = box.top
        }
        val numeral = countdownText.layoutParams as FrameLayout.LayoutParams
        numeral.topMargin = box.numeralTop
        countdownText.layoutParams = numeral
    }

    /**
     * One touch handler for the script block, and it separates a drag from a
     * tap: a touch that travels further than the system's touch slop is a
     * drag and only moves the block, while a touch that stays inside the slop
     * is a tap and does what a tap on the picture does. That is what stops a
     * stray touch while positioning the script from starting a clip.
     */
    private val dragOverlay = View.OnTouchListener { _, event ->
        if (editing) {
            false
        } else {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    dragStartX = event.rawX
                    dragStartY = event.rawY
                    dragBaseX = overlayOffsetX
                    dragBaseY = overlayOffsetY
                    dragged = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    // Whether this is still a tap, and where the block goes if
                    // it is a drag, is OverlayDrag's question; the screen only
                    // carries the answer into its own fields.
                    val move = OverlayDrag.move(
                        startX = dragStartX,
                        startY = dragStartY,
                        baseX = dragBaseX,
                        baseY = dragBaseY,
                        x = event.rawX,
                        y = event.rawY,
                        slop = touchSlop,
                        alreadyDragged = dragged
                    )
                    dragged = move.dragged
                    if (dragged) {
                        overlayOffsetX = move.offsetX
                        overlayOffsetY = move.offsetY
                        applyOverlayGeometry()
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (dragged) {
                        TeleprompterScript.setOffset(this, overlayOffsetX, overlayOffsetY)
                    } else {
                        onPreviewTap()
                    }
                    dragged = false
                    true
                }
                MotionEvent.ACTION_CANCEL -> {
                    dragged = false
                    true
                }
                else -> false
            }
        }
    }

    /**
     * A tap on the picture. With the controls showing it does nothing, so a
     * stray touch cannot start a clip; with them hidden it starts one, and a
     * second tap stops it.
     */
    internal fun onPreviewTap() {
        if (!controlsHidden) return
        when {
            recording -> stopRecording()
            counting -> Unit
            else -> beginCountdown()
        }
    }

    internal fun countingNow(): Boolean = counting

    /** Width button: full width, then a column, then narrower. */
    internal fun cycleWidth() {
        widthPercent = TeleprompterLayout.nextWidthPercent(widthPercent)
        TeleprompterScript.setWidthPercent(this, widthPercent)
        updateWidthLabel()
        applyOverlayGeometry()
    }

    /**
     * Asks for the clip length and takes any number of seconds he types,
     * between [TeleprompterScript.MIN_CLIP_SECONDS] and
     * [TeleprompterScript.MAX_CLIP_SECONDS]. The quick lengths are there for
     * one tap; the field is the point, so a clip can be 7 s or 90 s without
     * stepping through presets. 20 s is where a fresh install starts.
     */
    internal fun showClipLengthDialog() {
        if (recording) return
        val field = android.widget.EditText(this).apply {
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
            setText((clipMs / 1000).toString())
            setSelection(text.length)
        }
        val quick = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            for (choice in TeleprompterScript.CLIP_CHOICES_MS) {
                addView(button().apply {
                    text = TeleprompterScript.clipLabel(choice)
                    setOnClickListener {
                        field.setText((choice / 1000).toString())
                        field.setSelection(field.text.length)
                    }
                }, cell())
            }
        }
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), dp(4))
            addView(TextView(this@TeleprompterActivity).apply {
                text = "Clip length in seconds (" +
                    TeleprompterScript.MIN_CLIP_SECONDS + " to " +
                    TeleprompterScript.MAX_CLIP_SECONDS + ")"
            })
            addView(field)
            addView(quick)
        }
        android.app.AlertDialog.Builder(this)
            .setTitle("Clip length")
            .setView(column)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Set") { _, _ -> applyTypedClipLength(field.text.toString()) }
            .show()
    }

    /**
     * The Set button's work: a typed length, held inside the range by
     * [setClipSeconds]. Anything that is not a number leaves the length alone,
     * which is what the dialog's own field can deliver when it is left empty.
     */
    internal fun applyTypedClipLength(typedText: String) {
        val typed = TeleprompterScript.parseClipSeconds(typedText)
        if (typed != null) setClipSeconds(typed)
    }

    /**
     * Sets the clip length in seconds, held inside the range, and makes the
     * button, the countdown and the status line agree with it.
     */
    internal fun setClipSeconds(seconds: Int) {
        if (recording) return
        clipMs = TeleprompterScript.clipMsForSeconds(seconds)
        TeleprompterScript.setClipMs(this, clipMs)
        clipBtn.text = "Clip " + TeleprompterScript.clipLabel(clipMs)
        progress.max = clipMs.toInt()
        refreshSoundState()
        DiagLog.log(this, "camera", "clip-length", detail = "seconds=${clipMs / 1000}")
    }

    /** Left preset: against the left edge, where the lens is in landscape. */
    internal fun snapToLeft() {
        overlayOffsetX = 0
        TeleprompterScript.setOffset(this, overlayOffsetX, overlayOffsetY)
        applyOverlayGeometry()
    }

    /** The only chrome left while the controls are hidden: a red dot and
     *  the seconds left, so a recording in progress is unmistakable. */
    private fun updateRecBadge(elapsedMs: Long) {
        if (controlsHidden && recording) {
            recBadge.text = "\u25CF ${TeleprompterScript.secondsLeft(elapsedMs, clipMs)}s"
            recBadge.visibility = View.VISIBLE
        } else {
            recBadge.visibility = View.GONE
        }
    }

    /** The numeral's size, which is arithmetic and lives in TeleprompterLayout. */
    private fun countdownTextSp(): Float {
        val dm = resources.displayMetrics
        return TeleprompterLayout.countdownTextSp(dm.heightPixels, dm.scaledDensity)
    }

    private fun updateWidthLabel() {
        if (::widthBtn.isInitialized) widthBtn.text = "W$widthPercent"
    }

    /** The camera id and size for this phone; front first, back if there is none. */
    private fun openCamera() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA)
            != PackageManager.PERMISSION_GRANTED
        ) {
            statusLine.text = "bidik needs the camera to record this clip"
            return
        }
        if (camera != null) return
        val manager = getSystemService(Context.CAMERA_SERVICE) as CameraManager
        try {
            val ids = cameraIds(manager)
            val front = ids.firstOrNull {
                manager.getCameraCharacteristics(it)
                    .get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_FRONT
            }
            frontFacing = front != null
            val id = front ?: ids.firstOrNull {
                manager.getCameraCharacteristics(it)
                    .get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK
            }
            if (id == null) {
                statusLine.text = "this phone reports no camera"
                return
            }
            val characteristics = manager.getCameraCharacteristics(id)
            sensorOrientation = characteristics.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90
            val sizes = characteristics
                .get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
                ?.getOutputSizes(SurfaceTexture::class.java)
                ?.map { CameraSizes.Size(it.width, it.height) }
                ?: emptyList()
            val size = CameraSizes.choose(sizes) ?: CameraSizes.Size(720, 1280)
            chosen = size
            applyPreviewShape(size)
            cameraThread = HandlerThread("teleprompter-camera").also { it.start() }
            cameraHandler = Handler(cameraThread!!.looper)
            manager.openCamera(id, deviceCallback, cameraHandler)
        } catch (e: Exception) {
            statusLine.text = "could not open the camera"
            logCameraFailure(this, e)
        }
    }

    /** One stream size for preview and recording: the preview then shows
     *  exactly the frame that is recorded, at the right shape. */
    private fun applyPreviewShape(size: CameraSizes.Size) {
        val dm = resources.displayMetrics
        val params = if (dm.widthPixels >= dm.heightPixels) {
            // Landscape: the sensor frame and the screen agree, so the
            // preview fills the height and keeps the frame's own shape.
            FrameLayout.LayoutParams(
                (dm.heightPixels.toLong() * size.long / size.short).toInt(),
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        } else {
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                (dm.widthPixels.toLong() * size.long / size.short).toInt()
            )
        }
        params.gravity = Gravity.CENTER
        val preview = previewView ?: return
        preview.layoutParams = params
        preview.holder.setFixedSize(size.width, size.height)
    }

    private val deviceCallback = object : CameraDevice.StateCallback() {
        override fun onOpened(device: CameraDevice) {
            camera = device
            deviceClose = { device.close() }
            startPreview(device)
        }

        override fun onDisconnected(device: CameraDevice) {
            closeDeviceNow()
            camera = null
            main.post { statusLine.text = "the camera was taken by another app" }
        }

        override fun onError(device: CameraDevice, error: Int) {
            closeDeviceNow()
            camera = null
            main.post { statusLine.text = "the camera stopped; open this screen again" }
            DiagLog.log(this@TeleprompterActivity, "camera", "failed", detail = "code=$error")
        }
    }

    /**
     * The preview session's answer, held as an object for the same reason the
     * recording one is: a test's [SessionHandle] stands in for the configured
     * session, so the ready line and the failure line run without a camera.
     */
    internal fun previewSessionEvents(surface: Surface) = object : SessionEvents {
        override fun onReady(handle: SessionHandle) {
            session = handle
            try {
                handle.repeatingRequest(CameraDevice.TEMPLATE_PREVIEW, listOf(surface))
                main.post {
                    if (!recording) statusLine.text =
                        "ready - the clip stops itself at " +
                        "${TeleprompterScript.CLIP_MS / 1000} seconds"
                }
            } catch (e: Exception) {
                logCameraFailure(this@TeleprompterActivity, e)
            }
        }

        override fun onFailed() {
            onPreviewConfigureFailed()
        }
    }

    private fun startPreview(device: CameraDevice) {
        val preview = previewView ?: return
        val surface = preview.holder.surface ?: return
        if (!surface.isValid) return
        try {
            openSession(
                device,
                listOf(surface),
                previewSessionEvents(surface),
                cameraHandler
            )
        } catch (e: Exception) {
            DiagLog.log(this, "camera", "failed", detail = "category=" + DiagLog.errorCategory(e))
        }
    }

    /**
     * The preview session's failure: the camera is there but will not feed the
     * preview, which a phone reaches and a test cannot - Robolectric's camera
     * always configures. Its own method so the arm can be read, and the screen
     * says the same thing it would say on the phone.
     */
    internal fun onPreviewConfigureFailed() {
        main.post { statusLine.text = "the camera would not start" }
    }

    /** Three seconds of numbers over the live preview, then the clip starts. */
    private fun beginCountdown() {
        if (recording) return
        if (micTestThread?.isAlive == true) {
            statusLine.text = "wait for the microphone test to finish"
            return
        }
        // The clip shows the script, not the editing field.
        setEditing(false)
        counting = true
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA)
            != PackageManager.PERMISSION_GRANTED
        ) {
            // A refused countdown is not a countdown: leave the flag where it
            // was found, so a reader added later does not find the screen
            // saying it is counting when nothing is.
            counting = false
            statusLine.text = "bidik needs the camera to record this clip"
            return
        }
        TeleprompterScript.set(this, scriptField.text.toString())
        promptScroll.scrollTo(0, 0)
        startBtn.isEnabled = false
        scriptField.visibility = View.GONE
        var step = 0
        fun tick() {
            step++
            val label = TeleprompterScript.countdownLabel(step)
            if (label == null) {
                countdownText.visibility = View.GONE
                startRecording()
                return
            }
            countdownText.text = label
            countdownText.textSize = countdownTextSp()
            // Where the numeral actually went, so a countdown he cannot see
            // says where it was instead of needing another guess.
            DiagLog.log(
                this, "camera", "countdown",
                detail = "top=" +
                    ((countdownText.layoutParams as? FrameLayout.LayoutParams)?.topMargin ?: -1) +
                    " screen=" + resources.displayMetrics.heightPixels
            )
            countdownText.visibility = View.VISIBLE
            statusLine.text = "starting in ${TeleprompterScript.COUNTDOWN_SECONDS - step + 1}s"
            main.postDelayed({ tick() }, 1000L)
        }
        tick()
    }

    /**
     * The recording session's answer, held as an object so both arms run without
     * a camera: a test's [SessionHandle] stands in for the configured session,
     * and the screen does everything it would do on the phone - the repeating
     * request, the recorder, the countdown, the Start button giving way to Stop.
     */
    internal fun recordSessionEvents(recordSurface: Surface, withSound: Boolean) =
        object : SessionEvents {
            override fun onReady(handle: SessionHandle) {
                val preview = previewView ?: return
                session = handle
                try {
                    handle.repeatingRequest(
                        CameraDevice.TEMPLATE_RECORD,
                        listOf(preview.holder.surface, recordSurface)
                    )
                    val rec = recorder ?: error("the recorder went away before the session")
                    rec.start()
                    recording = true
                    counting = false
                    stopping = false
                    startedAt = System.currentTimeMillis()
                    output?.let { RecordingStore.setActive(this@TeleprompterActivity, it.name) }
                    DiagLog.log(
                        this@TeleprompterActivity, "camera",
                        if (withSound) "start_with_sound" else "start_without_sound",
                        detail = "size=${chosen?.width ?: 0}x${chosen?.height ?: 0} " +
                            "seconds=${TeleprompterScript.CLIP_MS / 1000}"
                    )
                    DiagLog.log(
                        this@TeleprompterActivity, "camera", "geometry",
                        detail = "sensor=$sensorOrientation " +
                            "rotation=${displayRotationDegrees()} " +
                            "front=$frontFacing"
                    )
                    main.post {
                        startBtn.visibility = View.GONE
                        stopBtn.visibility = View.VISIBLE
                        tickTape()
                    }
                } catch (e: Exception) {
                    main.post {
                        statusLine.text = "the recorder would not start"
                        restoreControls()
                    }
                    logCameraFailure(this@TeleprompterActivity, e)
                }
            }

            override fun onFailed() {
                main.post {
                    statusLine.text = "the camera would not start recording"
                    restoreControls()
                }
            }
        }

    private fun startRecording() {
        val preview = previewView ?: return
        stopIdleMeter("check stopped - this take is recording")
        val device = camera
        val size = chosen
        val withSound = micGrantedNow()
        val audioSource = if (withSound) pickAudioSource() else 0
        if (device == null || size == null) {
            statusLine.text = "the camera is not ready yet"
            counting = false
            restoreControls()
            return
        }
        val file = RecordingStore.newRecordingFile(this)
        val rec = newRecorder()
        try {
            if (withSound) rec.setAudioSource(audioSource)
            rec.setVideoSource(MediaRecorder.VideoSource.SURFACE)
            rec.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            rec.setOutputFile(file.absolutePath)
            rec.setVideoEncodingBitRate(
                RecordingStore.videoBitRate(size.width, size.height)
            )
            rec.setVideoFrameRate(30)
            rec.setVideoSize(size.width, size.height)
            rec.setVideoEncoder(MediaRecorder.VideoEncoder.H264)
            if (withSound) {
                rec.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                rec.setAudioChannels(1)
                rec.setAudioSamplingRate(44100)
                rec.setAudioEncodingBitRate(96000)
            }
            rec.setOrientationHint(orientationHint())
            rec.prepare()
        } catch (e: Exception) {
            file.delete()
            try {
                rec.release()
            } catch (_: Exception) {
            }
            statusLine.text = "the recorder would not start"
            DiagLog.log(this, "camera", "failed", detail = "category=" + DiagLog.errorCategory(e))
            restoreControls()
            return
        }
        recorder = rec
        output = file
        val recordSurface = rec.surface
        try {
            session?.close()
            session = null
            openSession(
                device,
                listOf(preview.holder.surface, recordSurface),
                recordSessionEvents(recordSurface, withSound),
                cameraHandler
            )
        } catch (e: Exception) {
            statusLine.text = "the camera would not start recording"
            DiagLog.log(this, "camera", "failed", detail = "category=" + DiagLog.errorCategory(e))
            restoreControls()
        }
    }

    /**
     * The microphone test he can run before recording: a few seconds of
     * listening with a live level meter and a plain verdict, using the same
     * source the clip will use. Nothing is written to disk, nothing leaves
     * the phone, and no clip is made.
     */
    internal fun startMicTest() {
        if (recording) return
        if (micTestThread?.isAlive == true) return
        if (!micGrantedNow()) {
            permissions.launch(arrayOf(Manifest.permission.RECORD_AUDIO))
            return
        }
        micTestBtn.isEnabled = false
        micMeter.progress = 0
        micMeter.visibility = View.VISIBLE
        statusLine.text = "listening - say something for three seconds"
        micTestThread = Thread {
            // Both sources, every time, and the louder one wins. This used to
            // try MIC and only fall back to CAMCORDER when MIC measured
            // silence, which made CAMCORDER a consolation prize: his camera
            // app records through CAMCORDER, and the audio recorders that use
            // MIC are the ones coming back as room tone.
            val micPeak = streamMic(
                MediaRecorder.AudioSource.MIC, 1500, MicProbe.SAMPLE_RATE
            ) { level ->
                main.post { micMeter.progress = MicProbe.meterPercent(level) }
            }
            val camcorderPeak = streamMic(
                MediaRecorder.AudioSource.CAMCORDER, 1500, MicProbe.SAMPLE_RATE
            ) { level ->
                main.post { micMeter.progress = MicProbe.meterPercent(level) }
            }
            DiagLog.log(
                this, "camera", "mic_test_sources",
                detail = "mic_peak=$micPeak camcorder_peak=$camcorderPeak"
            )
            var best = micPeak
            var bestSource = MediaRecorder.AudioSource.MIC
            if (camcorderPeak > micPeak) {
                best = camcorderPeak
                bestSource = MediaRecorder.AudioSource.CAMCORDER
            }
            // Remembered for the next take: a reading taken while he spoke is
            // worth more than any comparison taken in a quiet room.
            TeleprompterScript.setSpokenCheck(this, bestSource, best)
            DiagLog.log(this, "camera", "mic_test", detail = "mic_peak=$best")
            val verdict = MicProbe.verdictFor(best)
            main.post {
                micMeter.progress = 0
                micMeter.visibility = View.GONE
                micTestBtn.isEnabled = true
                statusLine.text = if (MicProbe.hasSignal(best)) {
                    "microphone: $verdict"
                } else {
                    "microphone: $verdict - check the phone's mic"
                }
            }
        }.also { it.start() }
    }

    /**
     * Which microphone source to record with: MIC first, CAMCORDER when MIC
     * measures silence. 0.1.19 wrote an AAC track of digital silence, so the
     * level each source delivers is measured and logged before the clip
     * starts; when neither has a signal the screen says so instead of
     * leaving another silent clip to be discovered afterwards.
     */
    /**
     * One measurement of a microphone source: source, milliseconds, sample rate
     * in, a peak out.
     *
     * A seam over [MicProbe.measure], the same shape as the dub screen's. A
     * JVM's AudioRecord delivers nothing, so every source there measures
     * silence, and the arm that keeps a working microphone could never run
     * anywhere but on his phone.
     */
    internal var measureMic: (Int, Int, Int) -> Int = MicProbe::measure

    /**
     * A microphone source listened to while it runs, each level handed back as
     * it arrives: source, milliseconds, a peak out.
     *
     * A seam over [MicProbe.stream], the listening the microphone test does. A
     * JVM's AudioRecord delivers nothing, so both sources there measure silence
     * and the arm that prefers the louder one could never run anywhere but on
     * his phone.
     */
    internal var streamMic: (Int, Int, Int, (Int) -> Unit) -> Int = MicProbe::stream

    /**
     * The recorder a clip is captured with.
     *
     * A seam, the same shape as the dub screen's player: a recorder that will
     * not prepare is a state a phone reaches - the encoder refuses the size, or
     * the microphone has been taken by another app - and a JVM cannot, and the
     * catch that tells him nothing was recorded is the only place that says so.
     */
    /**
     * The camera ids this phone reports.
     *
     * A seam over [CameraManager.getCameraIdList], which is where a phone that
     * refuses the camera service fails first: the catch that says the camera
     * could not be opened is the only place that tells him, and a JVM's camera
     * service answers every time.
     */
    internal var cameraIds: (CameraManager) -> Array<String> = CameraManager::getCameraIdList

    /**
     * A configured capture session, as far as this screen needs one: it asks for
     * a repeating request and it closes. The real one wraps a
     * [CameraCaptureSession]; a test hands over its own, which is how the arms
     * below run without a camera.
     */
    internal interface SessionHandle {
        fun repeatingRequest(template: Int, targets: List<Surface>)
        fun close()
    }

    /** What the camera says back about a session: it is ready, or it failed. */
    internal interface SessionEvents {
        fun onReady(handle: SessionHandle)
        fun onFailed()
    }

    /**
     * Asks the camera for a capture session.
     *
     * A seam over [CameraDevice.createCaptureSession], the call that fails when
     * the camera has been taken by another app or refuses the surfaces it is
     * given. The catch that says the camera would not start recording is the
     * only place that tells him, and a JVM's camera device always configures.
     */
    internal var openSession: (
        CameraDevice,
        List<Surface>,
        SessionEvents,
        Handler?
    ) -> Unit = { device, surfaces, events, handler ->
        device.createCaptureSession(
            surfaces,
            object : CameraCaptureSession.StateCallback() {
                override fun onConfigured(configured: CameraCaptureSession) {
                    events.onReady(object : SessionHandle {
                        override fun repeatingRequest(template: Int, targets: List<Surface>) {
                            val request = device
                                .createCaptureRequest(template)
                                .apply { targets.forEach { addTarget(it) } }
                                .build()
                            configured.setRepeatingRequest(request, null, handler)
                        }

                        override fun close() {
                            configured.close()
                        }
                    })
                }

                override fun onConfigureFailed(failed: CameraCaptureSession) {
                    events.onFailed()
                }
            },
            handler
        )
    }

    internal var newRecorder: () -> MediaRecorder = {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            MediaRecorder(this)
        } else {
            @Suppress("DEPRECATION")
            MediaRecorder()
        }
    }

    private fun pickAudioSource(): Int {
        statusLine.text = "checking the microphone"
        val mic = measureMic(MediaRecorder.AudioSource.MIC, 200, MicProbe.SAMPLE_RATE)
        DiagLog.log(this, "camera", "mic_probe", detail = "mic_peak=$mic")
        if (MicProbe.hasSignal(mic)) return MediaRecorder.AudioSource.MIC
        val camcorder = measureMic(MediaRecorder.AudioSource.CAMCORDER, 200, MicProbe.SAMPLE_RATE)
        DiagLog.log(this, "camera", "mic_probe", detail = "camcorder_peak=$camcorder")
        if (!MicProbe.hasSignal(camcorder)) {
            statusLine.text =
                "the microphone is delivering silence - check the phone's mic"
            DiagLog.log(this, "camera", "mic_silent")
        }
        return MicProbe.chooseSource(mic, camcorder)
    }

    /** Moves the tape and counts the clip down; stops it at 20 seconds. */
    private fun tickTape() {
        if (!recording) return
        val elapsed = System.currentTimeMillis() - startedAt
        progress.progress = elapsed.coerceAtMost(clipMs).toInt()
        statusLine.text = "recording - ${TeleprompterScript.secondsLeft(elapsed, clipMs)}s left"
        updateRecBadge(elapsed)
        promptScroll.scrollTo(
            0,
            TeleprompterScript.scrollOffsetPxFor(
                promptText.height, promptScroll.height, elapsed, clipMs
            )
        )
        if (elapsed >= clipMs) {
            stopRecording()
            return
        }
        main.postDelayed({ tickTape() }, 100L)
    }

    /**
     * Ends the clip and keeps the file. Safe to call twice: the timer and
     * the Stop button, or the timer and the screen going away, can race.
     */
    private fun stopRecording() {
        startIdleMeter()
        if (!recording || stopping) return
        stopping = true
        recording = false
        counting = false
        val rec = recorder
        val file = output
        recorder = null
        output = null
        val elapsed = System.currentTimeMillis() - startedAt
        var saved = false
        try {
            rec?.stop()
            saved = file != null && file.exists() && file.length() > 0
        } catch (e: Exception) {
            // stop() throws when no frame ever reached the encoder; the
            // file is then unplayable and is removed rather than listed.
            file?.delete()
            DiagLog.log(this, "camera", "failed", detail = "category=operation_failed")
        }
        try {
            rec?.reset()
            rec?.release()
        } catch (_: Exception) {
        }
        RecordingStore.clearActive(this)
        progress.progress = 0
        recBadge.visibility = View.GONE
        val savedFile = if (saved) file else null
        if (savedFile != null) {
            DiagLog.log(
                this, "camera", "saved",
                detail = "seconds=${(elapsed / 1000).toInt()} bytes=${savedFile.length()}"
            )
            statusLine.text = "saved ${savedFile.name} - it is in the list on the main screen"
            flash("saved")
        } else {
            statusLine.text = "nothing was saved"
        }
        restoreControls()
        camera?.let { device ->
            session?.close()
            session = null
            startPreview(device)
        }
        stopping = false
    }

    /** A short big word over the preview: the clear sign that it stopped. */
    private fun flash(label: String) {
        countdownText.text = label
        countdownText.textSize = SAVED_TEXT_SP
        countdownText.visibility = View.VISIBLE
        main.postDelayed({
            if (!recording) countdownText.visibility = View.GONE
        }, 1800L)
    }

    private fun restoreControls() {
        startBtn.isEnabled = true
        startBtn.visibility = View.VISIBLE
        scriptField.visibility = View.VISIBLE
        stopBtn.visibility = View.GONE
    }

    /**
     * The rotation the video needs so the saved clip stands upright. The
     * screen is locked to portrait, so the display rotation is 0 and the
     * sensor's own mounting angle is the answer; the display term is kept
     * so a future landscape mode does not silently produce sideways video.
     */
    private fun orientationHint(): Int =
        TeleprompterScript.orientationHintDegrees(
            sensorOrientation, displayRotationDegrees(), frontFacing
        )

    /**
     * The camera device's close, held as a seam.
     *
     * A JVM never holds a [CameraDevice], so a test cannot hand the screen one to
     * close; the screen sets this when the camera opens and lets go of it through
     * here. A phone's close can also refuse, which is what the catch is for.
     */
    internal var deviceClose: (() -> Unit)? = null

    private fun closeDeviceNow() {
        try {
            deviceClose?.invoke()
        } catch (_: Exception) {
        }
        deviceClose = null
    }

    private fun closeCamera() {
        try {
            session?.close()
        } catch (_: Exception) {
        }
        session = null
        closeDeviceNow()
        camera = null
        cameraThread?.quitSafely()
        cameraThread = null
        cameraHandler = null
    }

    override fun onResume() {
        super.onResume()
        val preview = previewView ?: return
        // Coming back from the system settings, the microphone may have
        // just been allowed; read it again rather than trusting a flag.
        refreshSoundState()
        if (camera == null && preview.holder.surface?.isValid == true) openCamera()
        startBtn.visibility = if (recording) View.GONE else View.VISIBLE
        stopBtn.visibility = if (recording) View.VISIBLE else View.GONE
    }

    override fun onStop() {
        // A recording cannot continue without the preview surface the
        // camera is feeding; finishing it here saves the clip instead of
        // leaving a broken file behind.
        if (recording) stopRecording()
        closeCamera()
        // The meter reads the microphone in short bursts. It must not keep
        // doing that once this screen is behind another app.
        meterRunner?.stop()
        meterRunner = null
        super.onStop()
    }

    override fun onDestroy() {
        meterRunner?.stop()
        meterRunner = null
        main.removeCallbacksAndMessages(null)
        closeCamera()
        super.onDestroy()
    }

    companion object {
        private const val EMPTY_SCRIPT = "no script yet - type or paste one below"

        /** Numerals big enough to read from arm's length in one glance. */

        /** Every button in a row is this tall, so the row has one baseline. */
        private const val CELL_HEIGHT_DP = 46

        /** The word that says the clip stopped, smaller than a numeral. */
        private const val SAVED_TEXT_SP = 48f

        fun intent(context: Context): Intent =
            Intent(context, TeleprompterActivity::class.java)
    }
}
