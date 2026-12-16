package com.vanipy.bidik

import android.Manifest
import android.app.AlertDialog
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.IntentFilter
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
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

/**
 * Home screen: plain-language status first, then the everyday controls
 * (screen recording, page captures, the queue), with diagnostics one
 * tap away at the bottom.
 *
 * Page-capture queues run on the local file transport: a queue JSON in
 * the app's files dir in, result files out. (The messaging pairing
 * prototype was removed in 0.1.12; the last commit with it is tagged
 * `pre-pairing-removal`.)
 */
class MainActivity : AppCompatActivity() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    /** Views of the open trim dialog (preview, timeline); set when the
     *  dialog opens, cleared when it dismisses. Read by the on-device
     *  trim test, which cannot reach the dialog's custom views through
     *  the emulator's accessibility tree. */
    internal var trimDialogViews: Pair<android.widget.ImageView, TrimTimelineView>? = null
    internal lateinit var status: TextView

    // Per-session system consent for screen recording. The result token
    // backs exactly one recording session and is handed to the service.
    private val recordConsent =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            if (result.resultCode == RESULT_OK && result.data != null) {
                val intent = Intent(this, ScreenRecordService::class.java).apply {
                    action = ScreenRecordService.ACTION_START
                    putExtra(ScreenRecordService.EXTRA_RESULT_CODE, result.resultCode)
                    putExtra(ScreenRecordService.EXTRA_RESULT_DATA, result.data)
                }
                ContextCompat.startForegroundService(this, intent)
                status.text = "recording the screen... stop from the notification or here"
                DiagLog.log(this, "record", "consent_granted")
            } else {
                status.text = "screen recording not started: consent not granted"
                DiagLog.log(this, "record", "consent_denied")
            }
            renderRecordSection()
        }

    /**
     * The dub screen reports back with the new file's name, or with why
     * it could not save. Either way the list is redrawn, so a finished
     * dub shows up without reopening the app.
     */
    private val dubLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val data = result.data
        val dubbed = data?.getStringExtra(DubActivity.EXTRA_DUBBED)
        val error = data?.getStringExtra(DubActivity.EXTRA_ERROR)
        val levels = data?.getStringExtra(DubActivity.EXTRA_LEVELS)
        when {
            dubbed != null -> {
                status.text = if (levels.isNullOrBlank()) {
                    "dub saved on this phone"
                } else {
                    "dub saved on this phone: $levels"
                }
                DiagLog.log(this, "dub", "added")
            }
            error != null -> status.text = error
        }
        renderRecordSection()
    }

    private lateinit var recordBtn: Button
    private lateinit var recordingsBox: LinearLayout
    private var updatingOptions = false
    private lateinit var delayLabel: TextView
    private lateinit var delaySlider: android.widget.SeekBar
    private lateinit var delayField: EditText
    private lateinit var autoStopLabel: TextView
    private lateinit var autoStopSlider: android.widget.SeekBar
    private lateinit var autoStopField: EditText
    private lateinit var barsSwitch: android.widget.Switch
    private var soundSwitch: android.widget.Switch? = null
    private lateinit var micSwitch: android.widget.Switch
    private lateinit var motionSwitch: android.widget.Switch
    private lateinit var dotSwitch: android.widget.Switch
    private lateinit var shakeSwitch: android.widget.Switch

    // The screen-recording panel as one view, so Hide can take it - and the
    // status line above it - out of a recording in one go. Everything else
    // on the screen stays usable.
    private lateinit var recordSection: LinearLayout
    private lateinit var hideBtn: Button
    private var controlsHidden = false

    private val recordStatusReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.getStringExtra(ScreenRecordService.EXTRA_STATE)) {
                ScreenRecordService.STATE_STARTING -> {
                    val left = intent.getIntExtra(ScreenRecordService.EXTRA_REMAINING_SEC, -1)
                    status.text = if (left > 0) {
                        "recording starts in ${left}s - switch to the screen to share"
                    } else {
                        "preparing the recorder..."
                    }
                }
                ScreenRecordService.STATE_RECORDING ->
                    status.text = if (intent.getBooleanExtra(
                            ScreenRecordService.EXTRA_SOUND_MISSING, false
                        )
                    ) {
                        "recording without the sound you chose (see the notification)"
                    } else {
                        "recording the screen... stop from the notification or here"
                    }
                ScreenRecordService.STATE_SAVED -> status.text = "recording saved on this phone"
                ScreenRecordService.STATE_FAILED -> status.text = "screen recording failed or was empty"
                ScreenRecordService.STATE_CANCELED -> status.text = "recording canceled before it started"
            }
            renderRecordSection()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        FrameDecoder.attach(this)

        // Main content: title, status, then one scrolling column with the
        // everyday sections. Section headers make the screen readable at a
        // glance.
        // The title line carries the build he is running and the
        // diagnostics, so both are one glance away on every screen.
        val diagnosticsBtn = Button(this).apply {
            text = "Diagnostics"
            setOnClickListener { showDiagnostics() }
        }
        // The screen recording panel lives behind this: the home screen is
        // the camera, the script and the saved clips, and the recording
        // panel opens over the bottom of it on demand. Opening and closing
        // it is also what keeps it out of a screen recording - a panel that
        // is closed cannot be in the shot.
        hideBtn = Button(this).apply {
            text = "Menu"
            setOnClickListener { if (controlsHidden) showControls() else hideControls() }
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(TextView(this@MainActivity).apply {
                text = "bidik " + BuildConfig.VERSION_NAME
                textSize = 20f
                setPadding(24, 8, 8, 8)
                gravity = Gravity.CENTER_VERTICAL
            }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(diagnosticsBtn)
            addView(hideBtn)
        }
        status = TextView(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(24, 8, 24, 8) }

        recordingsBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        // Recording options, all visible at once: sliders for start
        // delay and auto-stop (no repeated tap-to-cycle),
        // switches for the on/off extras with full-width labels that
        // cannot truncate.
        fun optionSwitch(label: String, onChange: (Boolean) -> Unit):
                Pair<LinearLayout, android.widget.Switch> {
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            row.addView(TextView(this).apply {
                text = label
                setPadding(24, 8, 12, 8)
            }, LinearLayout.LayoutParams(0, -2, 1f))
            val sw = android.widget.Switch(this)
            sw.setOnCheckedChangeListener { _, isOn ->
                if (!updatingOptions) {
                    onChange(isOn)
                    renderRecordSection()
                }
            }
            row.addView(sw, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { rightMargin = 24 })
            return row to sw
        }
        // Value options pair a discrete-step slider with a seconds field
        // (numeric keyboard) so any value can be typed, not only the
        // slider's steps. His complaint on 0.1.34: the field sat below its
        // slider with the underline running past the panel edge, so the
        // number read as belonging to nothing. Label, slider and number now
        // share one line, the number is a boxed field inside the panel's
        // right edge, and the label no longer repeats the value.
        delayLabel = TextView(this).apply { text = "Start delay" }
        delaySlider = android.widget.SeekBar(this).apply {
            max = RecordOptions.DELAY_CHOICES.size - 1
        }
        delayField = secondsField { RecordOptions.setDelaySeconds(this, it) }
        autoStopLabel = TextView(this).apply { text = "Auto-stop" }
        autoStopSlider = android.widget.SeekBar(this).apply {
            max = RecordOptions.AUTOSTOP_CHOICES.size - 1
        }
        autoStopField = secondsField { RecordOptions.setAutoStopSeconds(this, it) }
        delaySlider.setOnSeekBarChangeListener(sliderListener { step ->
            RecordOptions.setDelaySeconds(this, RecordOptions.DELAY_CHOICES[step])
            renderRecordSection()
        })
        autoStopSlider.setOnSeekBarChangeListener(sliderListener { step ->
            RecordOptions.setAutoStopSeconds(this, RecordOptions.AUTOSTOP_CHOICES[step])
            renderRecordSection()
        })
        val optionsBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        optionsBox.addView(valueRow("Start delay", delaySlider, delayField))
        optionsBox.addView(valueRow("Auto-stop", autoStopSlider, autoStopField))
        val (barsRow, barsSw) = optionSwitch("Hide system bars") {
            RecordOptions.setBarsHidden(this@MainActivity, it)
        }
        barsSwitch = barsSw
        optionsBox.addView(barsRow)
        if (RecordOptions.soundSupported()) {
            val (row, sw) = optionSwitch("Game sound") {
                RecordOptions.setSoundEnabled(this@MainActivity, it)
            }
            soundSwitch = sw
            optionsBox.addView(row)
        }
        val (micRow, micSw) = optionSwitch("Microphone") {
            RecordOptions.setMicEnabled(this@MainActivity, it)
        }
        micSwitch = micSw
        optionsBox.addView(micRow)
        val (motionRow, motionSw) = optionSwitch("Motion log (CSV sidecar)") {
            RecordOptions.setMotionEnabled(this@MainActivity, it)
        }
        motionSwitch = motionSw
        optionsBox.addView(motionRow)
        val (dotRow, dotSw) = optionSwitch("Motion dot in the video") {
            RecordOptions.setDotEnabled(this@MainActivity, it)
        }
        dotSwitch = dotSw
        optionsBox.addView(dotRow)
        val (shakeRow, shakeSw) = optionSwitch("Handycam shake") {
            RecordOptions.setShakeEnabled(this@MainActivity, it)
        }
        shakeSwitch = shakeSw
        optionsBox.addView(shakeRow)
        recordBtn = Button(this).apply {
            // The one primary action: accent-filled, bold, and well
            // separated from the last switch so a stray thumb tap on
            // Handycam shake cannot start a recording.
            val accent = android.util.TypedValue().also {
                theme.resolveAttribute(androidx.appcompat.R.attr.colorAccent, it, true)
            }.data
            setBackgroundColor(accent)
            setTextColor(android.graphics.Color.WHITE)
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            textSize = 17f
            setPadding(24, 28, 24, 28)
            setOnClickListener { onRecordClicked() }
        }

        fun sectionHeader(label: String) = TextView(this).apply {
            text = label
            textSize = 16f
            setPadding(24, 24, 24, 4)
        }
        recordSection = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            addView(sectionHeader("Screen recording"))
            addView(optionsBox)
            addView(android.widget.Space(this@MainActivity).apply {
                minimumHeight = (28 * resources.displayMetrics.density).toInt()
            })
            addView(recordBtn, LinearLayout.LayoutParams(-1, -2).apply {
                leftMargin = 24
                rightMargin = 24
            })
        }
        // He prefers the saved clips on the home screen, so the camera, the
        // script and the clips are the home screen; the screen recording
        // panel opens from Menu.
        val mainColumn = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(sectionHeader("Camera with the script on screen"))
            addView(TextView(this@MainActivity).apply {
                text = "Records one 20-second clip from the front camera " +
                    "with your script drawn over the preview. The clip stops " +
                    "itself and lands in the list below like any other recording."
                setPadding(24, 0, 24, 12)
            })
            addView(Button(this@MainActivity).apply {
                text = "Open the teleprompter"
                setOnClickListener {
                    startActivity(TeleprompterActivity.intent(this@MainActivity))
                }
            })
            addView(recordingsBox)
            addView(recordSection)
        }
        val mainScroll = ScrollView(this).apply { addView(mainColumn) }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(header)
            addView(status)
            addView(mainScroll, LinearLayout.LayoutParams(-1, 0, 1f))
        }

        setContentView(content)
        DiagLog.log(this, "app", "open")
        logPreviousExit()
        DiagLog.log(this, "store", "inventory",
            detail = "store=" + RecordingStore.inventory(this))

        val filter = IntentFilter(ScreenRecordService.ACTION_STATUS)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(recordStatusReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("DEPRECATION")
            registerReceiver(recordStatusReceiver, filter)
        }
        renderRecordSection()
    }


    /**
     * Android requires the RECORD_AUDIO runtime grant for app-sound
     * capture too, so it is asked before the consent prompt whenever a
     * sound option is on. The answer either way continues to consent:
     * a decline means video-only, which the service says visibly.
     */
    private val audioPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) {
            launchRecordConsent()
        }

    private fun onRecordClicked() {
        if (RecordingStore.activeName(this) != null) {
            startService(
                Intent(this, ScreenRecordService::class.java)
                    .setAction(ScreenRecordService.ACTION_STOP)
            )
            return
        }
        val wantsAudio =
            RecordOptions.soundEnabled(this) || RecordOptions.micEnabled(this)
        val audioGranted = ContextCompat.checkSelfPermission(
            this, Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (wantsAudio && !audioGranted) {
            audioPermission.launch(Manifest.permission.RECORD_AUDIO)
            return
        }
        launchRecordConsent()
    }

    private fun launchRecordConsent() {
        val mgr = getSystemService(Context.MEDIA_PROJECTION_SERVICE)
            as android.media.projection.MediaProjectionManager
        recordConsent.launch(mgr.createScreenCaptureIntent())
    }

    /**
     * The record button doubles as the stop control while a session runs,
     * and saved recordings get an explicit share action. Recording files
     * are local; nothing is uploaded automatically.
     */
    internal fun renderRecordSection() {
        val activeName = RecordingStore.activeName(this)
        recordBtn.text = if (activeName != null) "Stop recording" else "Record screen"
        updatingOptions = true
        val delay = RecordOptions.delaySeconds(this)
        delaySlider.progress = sliderStep(RecordOptions.DELAY_CHOICES, delay)
        if (delayField.text.toString() != delay.toString()) delayField.setText(delay.toString())
        val autoStop = RecordOptions.autoStopSeconds(this)
        autoStopSlider.progress = sliderStep(RecordOptions.AUTOSTOP_CHOICES, autoStop)
        if (autoStopField.text.toString() != autoStop.toString()) {
            autoStopField.setText(autoStop.toString())
        }
        barsSwitch.isChecked = RecordOptions.barsHidden(this)
        soundSwitch?.isChecked = RecordOptions.soundEnabled(this)
        micSwitch.isChecked = RecordOptions.micEnabled(this)
        motionSwitch.isChecked = RecordOptions.motionEnabled(this)
        dotSwitch.isChecked = RecordOptions.dotEnabled(this)
        shakeSwitch.isChecked = RecordOptions.shakeEnabled(this)
        updatingOptions = false
        recordingsBox.removeAllViews()
        val recordings = RecordingStore.listSharable(this)
        if (recordings.isNotEmpty()) {
            recordingsBox.addView(TextView(this).apply {
                text = "recordings on this phone (local only; share is manual):"
                setPadding(24, 16, 24, 4)
            })
            for (file in recordings) {
                // The name goes on its own full-width line: four wide
                // buttons beside it squeezed it to zero width (the
                // "video is gone" scare: the row was there, the name
                // was not).
                val entry = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
                entry.addView(TextView(this).apply {
                    val bytes = file.length()
                    val size = if (bytes < 1024 * 1024) {
                        "${bytes / 1024} KB"
                    } else {
                        "${bytes / (1024 * 1024)} MB"
                    }
                    text = "${file.name}  $size"
                    setPadding(24, 20, 24, 4)
                })
                // Editing actions (Trim, Dub) sit on their own row above
                // the everyday ones: five wide buttons on one line
                // squeezed every label, the way four once squeezed the
                // file name itself.
                if (file.extension == "mp4") {
                    // Four buttons share the width inside the panel's side
                    // padding: before this the last one ran off the edge and
                    // read as "CLEAN U".
                    val editRow = LinearLayout(this).apply {
                        orientation = LinearLayout.HORIZONTAL
                        setPadding(24, 0, 24, 0)
                    }
                    editRow.addView(Button(this).apply {
                        text = "Trim"
                        setOnClickListener { showTrimExport(file) }
                    }, LinearLayout.LayoutParams(0, -2, 1f))
                    editRow.addView(Button(this).apply {
                        text = "Dub"
                        setOnClickListener { startDub(file) }
                    }, LinearLayout.LayoutParams(0, -2, 1f))
                    editRow.addView(Button(this).apply {
                        text = "Louder"
                        setOnClickListener { startLouder(file) }
                    }, LinearLayout.LayoutParams(0, -2, 1f))
                    editRow.addView(Button(this).apply {
                        text = "Clean up"
                        setOnClickListener { startCleaning(file) }
                    }, LinearLayout.LayoutParams(0, -2, 1f))
                    entry.addView(editRow)
                }
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    setPadding(24, 0, 24, 0)
                }
                row.addView(Button(this).apply {
                    text = "View"
                    setOnClickListener { previewRecording(file) }
                }, LinearLayout.LayoutParams(0, -2, 1f))
                row.addView(Button(this).apply {
                    text = "Share"
                    setOnClickListener { shareRecording(file) }
                }, LinearLayout.LayoutParams(0, -2, 1f))
                row.addView(Button(this).apply {
                    text = "Delete"
                    setOnClickListener { confirmDeleteRecording(file) }
                }, LinearLayout.LayoutParams(0, -2, 1f))
                entry.addView(row)
                recordingsBox.addView(entry)
            }
        }
    }

    /**
     * A seconds field with a numeric keyboard. Values are plain
     * seconds (0 = off for auto-stop) with no upper cap; incomplete
     * or negative input is ignored until it parses. [updatingOptions]
     * guards against feedback when renderRecordSection fills the
     * field itself.
     */
    /**
     * One line for a value option: its label, its slider, and the number it
     * is set to. The field is a boxed 64 dp cell inside the row's right
     * padding, so it cannot drift below the slider or run past the panel.
     */
    private fun valueRow(label: String, slider: android.widget.SeekBar, field: EditText) =
        LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(24, 6, 24, 6)
            addView(TextView(this@MainActivity).apply {
                text = label
                textSize = 14f
            }, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { rightMargin = 10 })
            addView(slider, LinearLayout.LayoutParams(0, -2, 1f))
            addView(field, LinearLayout.LayoutParams(dp(64), -2).apply { leftMargin = 10 })
            addView(TextView(this@MainActivity).apply {
                text = "s"
                textSize = 13f
            }, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { leftMargin = 4 })
        }

    private fun secondsField(onValue: (Int) -> Unit) = EditText(this).apply {
        inputType = android.text.InputType.TYPE_CLASS_NUMBER
        setEms(2)
        maxLines = 1
        gravity = Gravity.CENTER
        textSize = 14f
        setPadding(dp(4), dp(6), dp(4), dp(6))
        background = android.graphics.drawable.GradientDrawable().apply {
            setColor(0x22FFFFFF)
            cornerRadius = dp(8).toFloat()
            setStroke(dp(1), 0x66FFFFFF)
        }
        addTextChangedListener(object : android.text.TextWatcher {
            override fun afterTextChanged(s: android.text.Editable?) {
                if (updatingOptions) return
                val value = s?.toString()?.trim()?.toIntOrNull() ?: return
                if (value < 0) return
                onValue(value)
                renderRecordSection()
            }

            override fun beforeTextChanged(
                s: CharSequence?, start: Int, count: Int, after: Int
            ) {}

            override fun onTextChanged(
                s: CharSequence?, start: Int, before: Int, count: Int
            ) {}
        })
    }

    /** Slider position for a value: its own step, else the step below. */
    private fun sliderStep(choices: IntArray, value: Int): Int {
        val exact = choices.indexOf(value)
        return if (exact >= 0) exact else choices.indexOfLast { it < value }
            .coerceAtLeast(0)
    }

    /** Slider callback that only fires on real user drags. */
    private fun sliderListener(onStep: (Int) -> Unit) =
        object : android.widget.SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(
                seekBar: android.widget.SeekBar, progress: Int, fromUser: Boolean
            ) {
                if (fromUser && !updatingOptions) onStep(progress)
            }

            override fun onStartTrackingTouch(seekBar: android.widget.SeekBar) {}
            override fun onStopTrackingTouch(seekBar: android.widget.SeekBar) {}
        }

    internal fun shareRecording(file: File) {
        val uri = androidx.core.content.FileProvider.getUriForFile(
            this, "com.vanipy.bidik.fileprovider", file
        )
        val intent = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
            type = when (file.extension) {
                "gif" -> "image/gif"
                "csv" -> "text/csv"
                else -> "video/mp4"
            }
            putExtra(android.content.Intent.EXTRA_STREAM, uri)
            addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivity(android.content.Intent.createChooser(intent, "Share recording"))
        DiagLog.log(this, "record", "shared")
    }

    /**
     * Opens a recording in whatever viewer the phone has, so it can be
     * checked before anything is shared. Local playback only; the file
     * never leaves the phone for this.
     */
    internal fun previewRecording(file: File) {
        val uri = androidx.core.content.FileProvider.getUriForFile(
            this, "com.vanipy.bidik.fileprovider", file
        )
        val intent = android.content.Intent(android.content.Intent.ACTION_VIEW).apply {
            setDataAndType(
                uri,
                when (file.extension) {
                    "gif" -> "image/gif"
                    "csv" -> "text/csv"
                    else -> "video/mp4"
                }
            )
            addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivity(android.content.Intent.createChooser(intent, "View recording"))
        DiagLog.log(this, "record", "previewed")
    }

    /**
     * Opens the dub screen: play this recording and record a fresh voice
     * over it. The file is only read here; the dub is a new file.
     */
    internal fun startDub(file: File) {
        val intent = Intent(this, DubActivity::class.java)
            .putExtra(DubActivity.EXTRA_SOURCE, file.name)
        dubLauncher.launch(intent)
        DiagLog.log(this, "dub", "open")
    }

    /**
     * Makes a quiet recording louder as a new file: the picture is copied
     * unchanged and only the sound is re-encoded with a gain measured from
     * the track's own peak. The original stays exactly as it is.
     */
    internal fun startLouder(file: File) {
        status.text = "measuring the sound of ${file.name}..."
        scope.launch(Dispatchers.Default) {
            val plan = try {
                AudioLoudness.plan(file)
            } catch (e: Exception) {
                null
            }
            launch(Dispatchers.Main) {
                if (plan == null) {
                    status.text = "the sound of that recording could not be read"
                    return@launch
                }
                when {
                    !plan.levels.hasAudio -> {
                        status.text = "that recording has no sound to make louder"
                        AlertDialog.Builder(this@MainActivity)
                            .setTitle("no sound to raise")
                            .setMessage(
                                "this video has no audio track, so there is nothing to make louder."
                            )
                            .setPositiveButton("OK", null)
                            .show()
                    }
                    !plan.worthDoing -> {
                        status.text = "the sound is already loud enough"
                        AlertDialog.Builder(this@MainActivity)
                            .setTitle("already loud enough")
                            .setMessage(
                                "the sound already peaks at ${plan.levels.peakDb.toInt()} dB of " +
                                    "full scale, so raising it would only distort it. " +
                                    "nothing was changed."
                            )
                            .setPositiveButton("OK", null)
                            .show()
                    }
                    else -> confirmLouder(file, plan)
                }
            }
        }
    }

    private fun confirmLouder(file: File, plan: AudioLoudness.Plan) {
        val peak = plan.levels.peakDb.toInt()
        val mean = plan.levels.meanDb.toInt()
        val gain = plan.gainDb.toInt()
        val after = plan.afterPeakDb.toInt()
        AlertDialog.Builder(this)
            .setTitle("make ${file.name} louder?")
            .setMessage(
                "the sound is quiet: it peaks at $peak dB and averages $mean dB of full scale.\n\n" +
                    "making it louder raises the whole track by $gain dB, so the peaks sit at " +
                    "$after dB without distorting. the microphone's own hiss comes up with the voice.\n\n" +
                    "the picture is copied unchanged and a new file is written; the original " +
                    "stays as it is."
            )
            .setPositiveButton("Make it louder") { _, _ -> runLouder(file, plan) }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun runLouder(file: File, plan: AudioLoudness.Plan) {
        val target = RecordingStore.newLouderFile(this)
        status.text = "making it louder..."
        scope.launch(Dispatchers.Default) {
            val started = System.currentTimeMillis()
            try {
                val result = AudioLoudness.boost(file, target, plan.gain) { done, total ->
                    val percent = if (total > 0) (done * 100L / total).toInt() else 0
                    launch(Dispatchers.Main) {
                        status.text = "making it louder... $percent%"
                    }
                }
                DiagLog.log(
                    this@MainActivity, "louder", "saved",
                    ms = System.currentTimeMillis() - started,
                    detail = "gain=${result.gainDb.toInt()} " +
                        "before=${result.beforeDb.toInt()} after=${result.afterDb.toInt()}"
                )
                launch(Dispatchers.Main) {
                    status.text = "louder copy saved: ${target.name} " +
                        "(peaks ${result.beforeDb.toInt()} dB to ${result.afterDb.toInt()} dB)"
                    renderRecordSection()
                }
            } catch (e: Exception) {
                DiagLog.log(
                    this@MainActivity, "louder", "failed",
                    ms = System.currentTimeMillis() - started,
                    detail = "category=${DiagLog.errorCategory(e)}"
                )
                launch(Dispatchers.Main) {
                    status.text = "the louder copy could not be saved; the original is untouched"
                    renderRecordSection()
                }
            }
        }
    }

    /**
     * Removes background noise from a recording as a new file, with
     * rnnoise: the picture is copied unchanged and only the sound is
     * decoded, cleaned and encoded again. The original stays as it is.
     */
    internal fun startCleaning(file: File) {
        status.text = "measuring the sound of ${file.name}..."
        scope.launch(Dispatchers.Default) {
            val plan = try {
                SoundCleaner.plan(file)
            } catch (e: Exception) {
                null
            }
            launch(Dispatchers.Main) {
                when {
                    plan == null -> status.text = "the sound of that recording could not be read"
                    !plan.usable -> {
                        status.text = plan.reason
                        AlertDialog.Builder(this@MainActivity)
                            .setTitle("nothing to clean")
                            .setMessage(plan.reason)
                            .setPositiveButton("OK", null)
                            .show()
                    }
                    else -> confirmCleaning(file, plan)
                }
            }
        }
    }

    private fun confirmCleaning(file: File, plan: SoundCleaner.Plan) {
        val peak = plan.levels.peakDb.toInt()
        val mean = plan.levels.meanDb.toInt()
        AlertDialog.Builder(this)
            .setTitle("remove background noise from ${file.name}?")
            .setMessage(
                "this cleans the voice and pushes down the room: hiss, hum and " +
                    "the air in the room. the sound peaks at $peak dB and averages " +
                    "$mean dB now.\n\n" +
                    "it cannot remove other people talking, and it can make a " +
                    "clip with no speech in it sound odd. the picture is copied " +
                    "unchanged and a new file is written; the original stays as it is."
            )
            .setPositiveButton("Clean it") { _, _ -> runCleaning(file) }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun runCleaning(file: File) {
        val target = RecordingStore.newCleanedFile(this)
        status.text = "removing background noise..."
        scope.launch(Dispatchers.Default) {
            val started = System.currentTimeMillis()
            try {
                val result = SoundCleaner.clean(file, target) { done, total ->
                    val percent = if (total > 0) (done * 100L / total).toInt() else 0
                    launch(Dispatchers.Main) {
                        status.text = "removing background noise... $percent%"
                    }
                }
                DiagLog.log(
                    this@MainActivity, "noise", "saved",
                    ms = System.currentTimeMillis() - started,
                    detail = "before=${result.beforeDb.toInt()} " +
                        "after=${result.afterDb.toInt()} " +
                        "frames=${result.framesProcessed} voice=${result.framesWithVoice}"
                )
                launch(Dispatchers.Main) {
                    status.text = "cleaned copy saved: ${target.name} " +
                        "(peak ${result.beforeDb.toInt()} dB to ${result.afterDb.toInt()} dB)"
                    renderRecordSection()
                }
            } catch (e: Exception) {
                DiagLog.log(
                    this@MainActivity, "noise", "failed",
                    ms = System.currentTimeMillis() - started,
                    detail = "category=${DiagLog.errorCategory(e)}"
                )
                launch(Dispatchers.Main) {
                    status.text = "the cleaned copy could not be saved; the original is untouched"
                    renderRecordSection()
                }
            }
        }
    }

    /**
     * Saved recordings only leave the list by an explicit delete, and
     * the delete always asks first. The file is removed from the phone;
     * there is no undo.
     */
    internal fun confirmDeleteRecording(file: File) {
        AlertDialog.Builder(this)
            .setTitle("delete ${file.name}?")
            .setMessage("this removes the file from the phone. this cannot be undone.")
            .setPositiveButton("Delete") { _, _ ->
                if (RecordingStore.delete(this, file.name)) {
                    DiagLog.log(this, "record", "deleted", detail = file.name)
                    DiagLog.log(this, "store", "inventory",
                        detail = "store=" + RecordingStore.inventory(this))
                }
                renderRecordSection()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    /**
     * Trim editor for one recording: a scrubbable frame preview over a
     * thumbnail strip with draggable start/end handles, the loop search
     * (same-screen recurrence) offering candidates for looping GIFs,
     * and export either as a looping GIF or as a trimmed MP4. The
     * start/end fields stay editable as frame numbers. The source MP4
     * is never modified.
     */
    internal fun showTrimExport(file: File) {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24, 8, 24, 8)
        }
        val state = TextView(this).apply { text = "looking for loop points..." }
        val candidatesBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        // Start/end are frame numbers at the 30fps capture cadence:
        // whole numbers, matching the frames the preview and the
        // thumbnail strip actually show.
        val fps = CaptureEngine.FRAME_RATE.toLong()
        fun msToFrame(timeMs: Long): Long = Math.round(timeMs * fps / 1000.0)
        fun frameToMs(frame: Long): Long = frame * 1000L / fps
        val startField = EditText(this).apply {
            hint = "start (frame)"
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
        }
        val endField = EditText(this).apply {
            hint = "end (frame)"
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
        }
        val exportBtn = Button(this).apply { text = "Export GIF" }
        val exportMp4Btn = Button(this).apply { text = "Export MP4" }
        // One cancel control for every export kind; visible only while
        // an export runs. Cancelled exports delete their .part file.
        val exportCancelled = java.util.concurrent.atomic.AtomicBoolean(false)
        val cancelExportBtn = Button(this).apply {
            text = "Cancel export"
            visibility = View.GONE
            setOnClickListener { exportCancelled.set(true) }
        }
        // Copy-cut (fast, lossless, starts on a keyframe) versus
        // re-encoded exact frame cut (slower, frame-precise).
        val exactBox = CheckBox(this).apply {
            text = "exact frame cut (re-encode, slower; starts on any frame)"
        }

        // TikTok-style frames viewer for choosing start/end by eye: a
        // scrubbable preview above a thumbnail strip with draggable
        // handles. The auto-detected candidates still fill the span;
        // the frame fields stay editable as the precise fallback.
        val frameSource = RetrieverFrameSource(file)
        val preview = android.widget.ImageView(this).apply {
            setBackgroundColor(android.graphics.Color.BLACK)
            scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
            // TalkBack (and UI tests) can only see views that are
            // important for accessibility; a bare ImageView/custom View
            // without a description is skipped.
            contentDescription = "frame preview"
            importantForAccessibility = android.view.View.IMPORTANT_FOR_ACCESSIBILITY_YES
        }
        val timeline = TrimTimelineView(this).apply {
            contentDescription = "trim timeline"
            importantForAccessibility = android.view.View.IMPORTANT_FOR_ACCESSIBILITY_YES
        }
        val density = resources.displayMetrics.density
        box.addView(preview, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, (220 * density).toInt()))
        box.addView(timeline, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, (56 * density).toInt()))
        box.addView(state)
        val progressPanel = ExportProgressPanel(this)
        box.addView(progressPanel)
        box.addView(candidatesBox)
        box.addView(startField)
        box.addView(endField)
        val exportRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        exportRow.addView(exportBtn, LinearLayout.LayoutParams(0, -2, 1f))
        exportRow.addView(exportMp4Btn, LinearLayout.LayoutParams(0, -2, 1f))
        exportRow.addView(cancelExportBtn, LinearLayout.LayoutParams(0, -2, 1f))
        box.addView(exportRow)
        box.addView(exactBox)
        // ScrollView: with loop candidates listed, the content can
        // outgrow the dialog, and an unscrollable LinearLayout then
        // clips the bottom views mid-button (the 0.1.13 empty-bar
        // export buttons on the A24).
        val dialog = AlertDialog.Builder(this)
            .setTitle("trim ${file.name}")
            .setView(android.widget.ScrollView(this).apply { addView(box) })
            .setNegativeButton("Close", null)
            .show()

        // Preview decode: latest-wins with NO backlog. One queued
        // request a newer drag already replaced returns before it
        // decodes, so at most one stale decode is ever in flight. Every
        // decode goes through FrameDecoder, the app-wide single-session
        // gate: the loop search's own decoder used to run beside this
        // one, and on hardware-only codecs (his A24) both sessions then
        // failed every decode - the 0.1.11 phone bug no software-codec
        // test could see.
        val previewDecoder = java.util.concurrent.Executors.newSingleThreadExecutor { r ->
            Thread(r, "trim-preview")
        }
        trimDialogViews = preview to timeline
        dialog.setOnDismissListener {
            trimDialogViews = null
            previewDecoder.shutdown()
            timeline.release()
        }
        val previewRequests = java.util.concurrent.atomic.AtomicLong(0)
        fun showFrameAt(timeMs: Long) {
            val request = previewRequests.incrementAndGet()
            try {
                previewDecoder.execute {
                    if (request != previewRequests.get()) return@execute
                    val bmp = FrameDecoder.frameAt(
                        file.absolutePath, timeMs * 1000L,
                        preview.width.coerceAtLeast(320),
                        FrameDecoder.PRIORITY_PREVIEW
                    )
                    runOnUiThread {
                        if (bmp != null && request == previewRequests.get()) preview.setImageBitmap(bmp)
                    }
                }
            } catch (e: java.util.concurrent.RejectedExecutionException) {
                // Dialog already dismissed; nothing to show the frame on.
            }
        }
        timeline.listener = { startMs, endMs, _, previewMs ->
            startField.setText(msToFrame(startMs).toString())
            endField.setText(msToFrame(endMs).toString())
            showFrameAt(previewMs)
        }
        fun applyFieldsToHandles() {
            val s = startField.text.toString().toLongOrNull() ?: return
            val e = endField.text.toString().toLongOrNull() ?: return
            timeline.setSpan(frameToMs(s), frameToMs(e))
        }
        startField.setOnFocusChangeListener { _, hasFocus -> if (!hasFocus) applyFieldsToHandles() }
        endField.setOnFocusChangeListener { _, hasFocus -> if (!hasFocus) applyFieldsToHandles() }
        if (frameSource.durationMs() > 0) {
            timeline.setSource(frameSource)
            showFrameAt(0L)
        } else {
            state.text = "could not read this recording's frames"
            timeline.visibility = android.view.View.GONE
            preview.visibility = android.view.View.GONE
            frameSource.close()
        }

        // Keyframe tick marks on the timeline: where a copy-cut MP4
        // would really start. Read from the container index (no
        // decoder), so this never contends with frame decodes.
        scope.launch(kotlinx.coroutines.Dispatchers.Default) {
            val syncPoints = Mp4Trimmer.syncPointsMs(file)
            launch(kotlinx.coroutines.Dispatchers.Main) {
                timeline.setSyncPoints(syncPoints)
            }
        }

        // The loop search skips the same bands the hidden-bars option
        // crops away, so a clock change there cannot break a match. Its
        // sampling goes through the same FrameDecoder gate at the lowest
        // priority, so it can no longer starve or break the preview.
        // The loop search decodes the clip ONCE, sequentially, into
        // luma grids (FrameDecoder.gridsForAnalysis), then matches in
        // memory: the 0.1.12 per-sample seek pass made each of ~76
        // samples decode from the previous keyframe again, minutes on
        // a hardware decoder, with no progress shown - the "search
        // never ends" report. If the sequential pass fails it falls
        // back to the seek sampler, now with a time budget and a skip
        // button. Sampling shares the app-wide FrameDecoder gate at
        // the lowest priority, so the preview keeps working meanwhile.
        val bands = if (RecordOptions.barsHidden(this)) SystemBars.bands(this) else null
        val metrics = resources.displayMetrics
        val searchCancelled = java.util.concurrent.atomic.AtomicBoolean(false)
        val skipSearchBtn = Button(this).apply {
            text = "Skip search"
            setOnClickListener { searchCancelled.set(true) }
        }
        box.addView(skipSearchBtn, box.indexOfChild(candidatesBox) + 1)
        scope.launch(kotlinx.coroutines.Dispatchers.Default) {
            val searchStart = System.currentTimeMillis()
            val path = file.absolutePath
            val clipMs = frameSource.durationMs()
            val totalFrames = if (clipMs > 0) (clipMs * fps / 1000L).toInt() + 1 else 0
            fun reportProgress(stage: String, done: Int, total: Int) {
                val secs = (System.currentTimeMillis() - searchStart) / 1000
                launch(kotlinx.coroutines.Dispatchers.Main) {
                    state.text = "loop search: $stage $done of $total (${secs}s)..."
                }
            }
            val grids = FrameDecoder.gridsForAnalysis(
                path,
                LoopAnalyzer.GRID_W,
                LoopAnalyzer.GRID_H,
                Int.MAX_VALUE,
                Long.MAX_VALUE,
                onProgress = { done, total -> reportProgress("reading frames", done, total) },
                shouldStop = { searchCancelled.get() }
            )
            val analysis: LoopAnalyzer.Analysis? = if (grids != null && grids.size >= 3) {
                reportProgress("comparing", grids.size, grids.size)
                val skipTop = (LoopAnalyzer.GRID_H *
                    (if (bands != null && metrics.heightPixels > 0) {
                        bands.topPx.toFloat() / metrics.heightPixels
                    } else 0f)).toInt()
                val skipBottom = (LoopAnalyzer.GRID_H *
                    (if (bands != null && metrics.heightPixels > 0) {
                        bands.bottomPx.toFloat() / metrics.heightPixels
                    } else 0f)).toInt()
                val frames = grids.map {
                    LoopFinder.Frame(
                        it.timeMs, LoopAnalyzer.GRID_W, LoopAnalyzer.GRID_H,
                        it.luma, skipTop, skipBottom
                    )
                }
                val found = LoopAnalyzer.analyzeFrames(frames)
                LoopAnalyzer.Analysis(
                    found, grids.size, totalFrames,
                    stoppedEarly = totalFrames > 0 && grids.size < totalFrames - 1,
                    cancelled = searchCancelled.get()
                )
            } else {
                null
            }
            val usedSequential = analysis != null
            if (!usedSequential) {
                // The sequential one-decode pass failed; the seek
                // fallback is the slow path (minutes on a hardware
                // decoder), so the log must say we took it.
                DiagLog.log(this@MainActivity, "loop", "sequential-failed")
            }
            val final: LoopAnalyzer.Analysis = analysis ?: try {
                LoopAnalyzer.analyze(
                    file,
                    maskTopFraction = if (bands != null && metrics.heightPixels > 0) {
                        bands.topPx.toFloat() / metrics.heightPixels
                    } else 0f,
                    maskBottomFraction = if (bands != null && metrics.heightPixels > 0) {
                        bands.bottomPx.toFloat() / metrics.heightPixels
                    } else 0f,
                    durationMs = clipMs,
                    sampler = { timeUs ->
                        FrameDecoder.frameAt(
                            path, timeUs, 320,
                            FrameDecoder.PRIORITY_ANALYSIS
                        )?.let { LoopAnalyzer.gridOf(it) }
                    },
                    onProgress = { sampled, total -> reportProgress("sampling", sampled, total) },
                    onStage = { stage, done, total -> reportProgress(stage, done, total) },
                    shouldStop = { searchCancelled.get() }
                )
            } catch (e: Exception) {
                launch(kotlinx.coroutines.Dispatchers.Main) {
                    state.text = "loop search failed; type the span by hand"
                    skipSearchBtn.visibility = android.view.View.GONE
                }
                return@launch
            }
            launch(kotlinx.coroutines.Dispatchers.Main) {
                skipSearchBtn.visibility = android.view.View.GONE
                val result = final.result
                DiagLog.log(this@MainActivity, "loop",
                    if (final.cancelled) "cancelled" else "searched",
                    ms = System.currentTimeMillis() - searchStart,
                    detail = "path=${if (usedSequential) "sequential" else "seek"} " +
                        "sampled=${final.sampledFrames} of ${final.totalFrames} " +
                        "candidates=${result.candidates.size}")
                val prefix = when {
                    final.cancelled ->
                        "search skipped after ${final.sampledFrames} frames - "
                    final.stoppedEarly ->
                        "searched ${final.sampledFrames} of ${final.totalFrames} frames (time limit) - "
                    else -> ""
                }
                val tookSecs = (System.currentTimeMillis() - searchStart) / 1000
                val took = " (took ${tookSecs}s)"
                if (result.candidates.isEmpty()) {
                    val base = if (result.bestEffort != null) {
                        "no clean loop found$took; best guess filled in - adjust by hand"
                    } else {
                        "no loop found in this recording$took; type the span by hand"
                    }
                    val motionCsv = java.io.File(
                        RecordingStore.dir(this@MainActivity),
                        file.nameWithoutExtension + ".motion.csv"
                    ).exists()
                    state.text = prefix + base + if (motionCsv) {
                        " (motion capture was on for this recording; a moving dot or shake breaks the loop match - re-record with motion, dot and shake off)"
                    } else ""
                } else {
                    state.text = prefix + "loop points found$took; tap one or adjust by hand:"
                }
                val fill = result.candidates.firstOrNull() ?: result.bestEffort
                if (fill != null) {
                    startField.setText(msToFrame(fill.startMs).toString())
                    endField.setText(msToFrame(fill.endMs).toString())
                }
                for (c in result.candidates) {
                    candidatesBox.addView(Button(this@MainActivity).apply {
                        text = "frames %d to %d - seam %d%%".format(
                            msToFrame(c.startMs), msToFrame(c.endMs), (c.seam * 100).toInt()
                        )
                        setOnClickListener {
                            startField.setText(msToFrame(c.startMs).toString())
                            endField.setText(msToFrame(c.endMs).toString())
                            timeline.setSpan(c.startMs, c.endMs)
                        }
                    })
                }
            }
        }

        exportBtn.setOnClickListener {
            val startFrame = startField.text.toString().toLongOrNull() ?: -1L
            val endFrame = endField.text.toString().toLongOrNull() ?: -1L
            val startMs = frameToMs(startFrame)
            val endMs = frameToMs(endFrame)
            if (startFrame < 0 || endFrame <= startFrame) {
                state.text = "start/end need frame numbers, end after start"
                return@setOnClickListener
            }
            // Wraparound check: a GIF loops instantly, so a span whose
            // first and last frames differ visibly (a page switch
            // inside it, say) flashes every cycle. Warn before
            // exporting; exporting anyway stays possible.
            exportBtn.isEnabled = false
            state.text = "checking the loop wraparound..."
            scope.launch(kotlinx.coroutines.Dispatchers.Default) {
                val a = FrameDecoder.frameAt(
                    file.absolutePath, startMs * 1000L, 320,
                    FrameDecoder.PRIORITY_EXPORT
                )?.let { LoopAnalyzer.gridOf(it) }
                val b = FrameDecoder.frameAt(
                    file.absolutePath, endMs * 1000L, 320,
                    FrameDecoder.PRIORITY_EXPORT
                )?.let { LoopAnalyzer.gridOf(it) }
                val seam = if (a != null && b != null) {
                    LoopFinder.seamScore(
                        LoopFinder.Frame(startMs, LoopAnalyzer.GRID_W, LoopAnalyzer.GRID_H, a),
                        LoopFinder.Frame(endMs, LoopAnalyzer.GRID_W, LoopAnalyzer.GRID_H, b)
                    )
                } else 1.0
                launch(kotlinx.coroutines.Dispatchers.Main) {
                    if (seam < 0.90) {
                        exportBtn.isEnabled = true
                        state.text = "span does not loop - adjust or export anyway"
                        AlertDialog.Builder(this@MainActivity)
                            .setTitle("This span does not loop")
                            .setMessage(
                                "The first and last frames match only ${(seam * 100).toInt()}%, " +
                                    "so the GIF will jump at the wraparound. Export anyway?"
                            )
                            .setPositiveButton("Export anyway") { _, _ ->
                                runGifExport(file, startMs, endMs, exportBtn, state, exportCancelled, cancelExportBtn, progressPanel)
                            }
                            .setNegativeButton("Cancel", null)
                            .show()
                    } else {
                        runGifExport(file, startMs, endMs, exportBtn, state, exportCancelled, cancelExportBtn, progressPanel)
                    }
                }
            }
        }

        exportMp4Btn.setOnClickListener {
            val startFrame = startField.text.toString().toLongOrNull() ?: -1L
            val endFrame = endField.text.toString().toLongOrNull() ?: -1L
            val startMs = frameToMs(startFrame)
            val endMs = frameToMs(endFrame)
            if (startFrame < 0 || endFrame <= startFrame) {
                state.text = "start/end need frame numbers, end after start"
                return@setOnClickListener
            }
            exportMp4Btn.isEnabled = false
            exportBtn.isEnabled = false
            state.text = "exporting mp4..."
            val progress = ExportProgress(if (exactBox.isChecked) "Re-encoding MP4" else "Cutting MP4")
            progressPanel.start(progress)
            exportCancelled.set(false)
            cancelExportBtn.visibility = View.VISIBLE
            DiagLog.log(this, "mp4trim", "start",
                detail = "span=${endMs - startMs}")
            val trimStart = System.currentTimeMillis()
            val runningMarker = java.io.File(cacheDir, EXPORT_MARKER)
            runningMarker.writeText("running")
            scope.launch(kotlinx.coroutines.Dispatchers.Default) {
                val target = RecordingStore.newTrimmedVideoFile(this@MainActivity)
                val partial = java.io.File(cacheDir, target.name + ".part")
                try {
                    partial.delete()
                    if (exactBox.isChecked) {
                        val outcome = Mp4ExactTrimmer.trim(file, startMs, endMs, partial,
                            shouldStop = { exportCancelled.get() },
                            progress = progress,
                            onFrame = { frame, total ->
                                // A checkpoint every 20 frames, with heap use,
                                // so a process kill mid-export leaves the last
                                // frame reached and the memory trend in the log.
                                if (frame % 20 == 0) {
                                    val rt = Runtime.getRuntime()
                                    DiagLog.log(this@MainActivity, "mp4trim", "checkpoint",
                                        detail = "frame=$frame of $total heap=" +
                                            "${(rt.totalMemory() - rt.freeMemory()) shr 20} of ${rt.maxMemory() shr 20}")
                                }
                            })
                        if (!partial.renameTo(target) || target.length() <= 0) {
                            partial.delete()
                            throw java.io.IOException("could not move the video into place")
                        }
                        DiagLog.log(this@MainActivity, "mp4trim", "exported",
                            detail = "frames=${outcome.videoSamples}")
                        DiagLog.log(this@MainActivity, "store", "inventory",
                            detail = "store=" + RecordingStore.inventory(this@MainActivity))
                        launch(kotlinx.coroutines.Dispatchers.Main) {
                            state.text = "saved ${target.name} (${outcome.videoSamples} frames" +
                                (if (outcome.audioSamples > 0) ", with sound" else "") +
                                ", starts exactly at frame $startFrame)"
                            exportMp4Btn.isEnabled = true
                            exportBtn.isEnabled = true
                            cancelExportBtn.visibility = View.GONE
                            progressPanel.stop()
                            renderRecordSection()
                        }
                    } else {
                        progress.plan(listOf("copying video without re-encoding"))
                        progress.advance()
                        val outcome = Mp4Trimmer.trim(file, startMs, endMs, partial,
                            shouldStop = { exportCancelled.get() },
                            progress = progress)
                        if (!partial.renameTo(target) || target.length() <= 0) {
                            partial.delete()
                            throw java.io.IOException("could not move the video into place")
                        }
                        DiagLog.log(this@MainActivity, "mp4trim", "exported",
                            detail = "frames=${outcome.videoSamples}")
                        DiagLog.log(this@MainActivity, "store", "inventory",
                            detail = "store=" + RecordingStore.inventory(this@MainActivity))
                        launch(kotlinx.coroutines.Dispatchers.Main) {
                            val snap = outcome.actualStartMs - startMs
                            state.text = "saved ${target.name} (${outcome.videoSamples} frames" +
                                (if (outcome.audioSamples > 0) ", with sound" else "") +
                                ")" + (if (snap != 0L) "; video starts ${-snap}ms earlier, on the nearest keyframe" else "")
                            exportMp4Btn.isEnabled = true
                            exportBtn.isEnabled = true
                            cancelExportBtn.visibility = View.GONE
                            progressPanel.stop()
                            renderRecordSection()
                        }
                    }
                } catch (e: Throwable) {
                    partial.delete()
                    if (e is java.util.concurrent.CancellationException) {
                        DiagLog.log(this@MainActivity, "mp4trim", "cancelled",
                            ms = System.currentTimeMillis() - trimStart)
                    } else {
                        DiagLog.log(this@MainActivity, "mp4trim", "failed",
                            ms = System.currentTimeMillis() - trimStart,
                            detail = "category=${DiagLog.errorCategory(e)}")
                    }
                    launch(kotlinx.coroutines.Dispatchers.Main) {
                        state.text = when (e) {
                            is java.util.concurrent.CancellationException ->
                                "export cancelled; nothing saved"
                            is OutOfMemoryError ->
                                "MP4 export ran out of memory; pick a shorter span"
                            else -> "MP4 export failed: ${e.message}"
                        }
                        exportMp4Btn.isEnabled = true
                        exportBtn.isEnabled = true
                        cancelExportBtn.visibility = View.GONE
                        progressPanel.stop()
                    }
                } finally {
                    runningMarker.delete()
                }
            }
        }
    }

    /**
     * Records why the previous process ended (Android's own exit
     * reason: low memory, crash, killed by the system...) and whether
     * an MP4 export was cut off by it. A process the system kills
     * cannot write its own last words, so this runs on the next open.
     */
    private fun logPreviousExit() {
        val marker = java.io.File(cacheDir, EXPORT_MARKER)
        if (marker.exists()) {
            marker.delete()
            DiagLog.log(this, "mp4trim", "interrupted")
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                val am = getSystemService(Context.ACTIVITY_SERVICE) as android.app.ActivityManager
                am.getHistoricalProcessExitReasons(packageName, 0, 1).firstOrNull()?.let { info ->
                    val name = when (info.reason) {
                        android.app.ApplicationExitInfo.REASON_LOW_MEMORY -> "low_memory"
                        android.app.ApplicationExitInfo.REASON_CRASH -> "crash"
                        android.app.ApplicationExitInfo.REASON_CRASH_NATIVE -> "crash_native"
                        android.app.ApplicationExitInfo.REASON_ANR -> "anr"
                        android.app.ApplicationExitInfo.REASON_SIGNALED -> "signaled"
                        android.app.ApplicationExitInfo.REASON_USER_REQUESTED -> "user_requested"
                        android.app.ApplicationExitInfo.REASON_USER_STOPPED -> "user_stopped"
                        android.app.ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "excessive_resource_usage"
                        android.app.ApplicationExitInfo.REASON_INITIALIZATION_FAILURE -> "initialization_failure"
                        android.app.ApplicationExitInfo.REASON_DEPENDENCY_DIED -> "dependency_died"
                        android.app.ApplicationExitInfo.REASON_PERMISSION_CHANGE -> "permission_change"
                        android.app.ApplicationExitInfo.REASON_EXIT_SELF -> "exit_self"
                        else -> "other"
                    }
                    DiagLog.log(this, "app", "previous_exit",
                        detail = "exit=$name importance=${info.importance}")
                }
            } catch (_: Exception) {
                // Diagnostics must never break the app.
            }
        }
    }

    override fun onStart() {
        super.onStart()
        ForegroundGate.foreground = true
    }

    override fun onStop() {
        // Heavy decoding pauses until Bidik is back on screen.
        ForegroundGate.foreground = false
        super.onStop()
    }

    @Suppress("DEPRECATION")
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        DiagLog.log(this, "app", "trim_memory",
            detail = "level=$level foreground=${ForegroundGate.foreground}")
    }

    override fun onResume() {
        super.onResume()
        renderRecordSection()
    }

    /** GIF export body, run after the wraparound check passes. */
    private fun runGifExport(
        file: File,
        startMs: Long,
        endMs: Long,
        exportBtn: Button,
        state: TextView,
        exportCancelled: java.util.concurrent.atomic.AtomicBoolean,
        cancelExportBtn: Button,
        progressPanel: ExportProgressPanel
    ) {
        exportBtn.isEnabled = false
        exportCancelled.set(false)
        cancelExportBtn.visibility = View.VISIBLE
        state.text = "exporting..."
        val progress = ExportProgress("Building GIF")
        progressPanel.start(progress)
        DiagLog.log(this, "gif", "start", detail = "span=${endMs - startMs} fps=${GifExporter.DEFAULT_FPS}")
        val gifStart = System.currentTimeMillis()
        scope.launch(kotlinx.coroutines.Dispatchers.Default) {
            val target = RecordingStore.newGifFile(this@MainActivity)
            val partial = java.io.File(cacheDir, target.name + ".part")
            try {
                partial.delete()
                val outcome = GifExporter.export(file, startMs, endMs, partial,
                    progress = progress,
                    decodeFrameAt = { timeUs ->
                        FrameDecoder.frameAt(
                            file.absolutePath, timeUs,
                            GifExporter.DEFAULT_MAX_WIDTH,
                            FrameDecoder.PRIORITY_EXPORT
                        )
                    },
                    shouldStop = { exportCancelled.get() })
                if (!partial.renameTo(target) || outcome.bytes <= 0) {
                    partial.delete()
                    throw java.io.IOException("could not move the GIF into place")
                }
                DiagLog.log(this@MainActivity, "gif", "exported",
                    ms = System.currentTimeMillis() - gifStart,
                    detail = "frames=${outcome.frames} bytes=${outcome.bytes}")
                DiagLog.log(this@MainActivity, "store", "inventory",
                    detail = "store=" + RecordingStore.inventory(this@MainActivity))
                launch(kotlinx.coroutines.Dispatchers.Main) {
                    state.text = "saved ${target.name} (${outcome.width}x${outcome.height}, " +
                        "${outcome.frames} frames, loops forever)"
                    exportBtn.isEnabled = true
                    cancelExportBtn.visibility = View.GONE
                    progressPanel.stop()
                    renderRecordSection()
                }
            } catch (e: Throwable) {
                // Throwable, not Exception: an OutOfMemoryError must
                // leave a log line and a cleaned-up partial too - a
                // silent process kill is exactly what this log is for.
                partial.delete()
                if (e is java.util.concurrent.CancellationException) {
                    DiagLog.log(this@MainActivity, "gif", "cancelled",
                        ms = System.currentTimeMillis() - gifStart)
                } else {
                    DiagLog.log(this@MainActivity, "gif", "failed",
                        ms = System.currentTimeMillis() - gifStart,
                        detail = "category=${DiagLog.errorCategory(e)}")
                }
                launch(kotlinx.coroutines.Dispatchers.Main) {
                    state.text = when (e) {
                        is java.util.concurrent.CancellationException ->
                            "export cancelled; nothing saved"
                        is OutOfMemoryError ->
                            "GIF export ran out of memory; pick a shorter span"
                        else -> "GIF export failed: ${e.message}"
                    }
                    exportBtn.isEnabled = true
                    cancelExportBtn.visibility = View.GONE
                    progressPanel.stop()
                }
            }
        }
    }


    /**
     * Opens the screen recording panel. The home screen is the camera, the
     * script and the saved clips; the recording panel is here when he wants
     * it and gone when he does not, which also keeps it out of the shot
     * while a recording runs. The recording itself is untouched either way:
     * the service keeps running and the notification still stops it.
     */
    internal fun showControls() {
        controlsHidden = false
        recordSection.visibility = View.VISIBLE
        hideBtn.text = "Close"
        DiagLog.log(this, "ui", "recording_panel_open")
    }

    /** Closes the screen recording panel. */
    internal fun hideControls() {
        controlsHidden = true
        recordSection.visibility = View.GONE
        hideBtn.text = "Menu"
        DiagLog.log(this, "ui", "recording_panel_closed")
    }

    internal fun controlsAreHidden(): Boolean = controlsHidden
    internal fun recordSectionView(): LinearLayout = recordSection
    internal fun hideButtonView(): Button = hideBtn

    /** Pixels for a dp value, for the paddings built here. */
    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun showDiagnostics() {
        val view = ScrollView(this).apply {
            addView(TextView(this@MainActivity).apply {
                text = DiagLog.header(this@MainActivity) + "\n\n" +
                    DiagLog.tail(this@MainActivity) +
                    "\n\nrecordings dir: " + RecordingStore.inventory(this@MainActivity)
                setPadding(24, 16, 24, 16)
                typeface = android.graphics.Typeface.MONOSPACE
                textSize = 11f
            })
        }
        AlertDialog.Builder(this)
            .setTitle("Diagnostics (no keys, no message or page contents)")
            .setView(view)
            .setPositiveButton("Share full log") { _, _ -> shareDiagnostics() }
            .setNegativeButton("Close", null)
            .show()
    }

    internal fun shareDiagnostics() {
        // The name carries the same minute the header reports, so two
        // exports never collide in a downloads folder.
        val export = File(cacheDir, "diagnostics/bidik-diagnostics-" + DiagLog.stamp() + ".txt")
        export.parentFile?.mkdirs()
        export.writeText(DiagLog.exportText(this))
        val uri = androidx.core.content.FileProvider.getUriForFile(
            this, "com.vanipy.bidik.fileprovider", export
        )
        val intent = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(android.content.Intent.EXTRA_STREAM, uri)
            addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivity(android.content.Intent.createChooser(intent, "Share diagnostics"))
    }

    override fun onDestroy() {
        super.onDestroy()
        try {
            unregisterReceiver(recordStatusReceiver)
        } catch (_: IllegalArgumentException) {
        }
        scope.cancel()
        ExportService.end(applicationContext)
    }

    companion object {
        const val EXPORT_MARKER = "mp4-export-running"
    }
}
