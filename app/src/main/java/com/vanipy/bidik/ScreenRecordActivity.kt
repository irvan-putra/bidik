package com.vanipy.bidik

import android.Manifest
import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat

/**
 * The screen recording screen: everything about recording the screen, and
 * nothing else.
 *
 * He asked for each recorder to be its own screen: the home screen is the
 * saved clips, with a button to the camera and a button to this. The start
 * delay, the auto stop, the sound and motion switches and the Record button
 * all live here, so the home screen never carries them.
 *
 * There is no Hide button here: he asked for it and then told us it is a
 * feature he does not want - "hiding the controls is useless feature in
 * screen recording screen". The camera screen keeps its own, where hiding
 * is about a shot being taken; this screen records other apps, so it is not.
 */
class ScreenRecordActivity : AppCompatActivity() {

    private lateinit var status: TextView
    private lateinit var recordBtn: Button
    private lateinit var panel: LinearLayout
    private lateinit var delaySlider: android.widget.SeekBar
    private lateinit var delayField: EditText
    private lateinit var autoStopSlider: android.widget.SeekBar
    private lateinit var autoStopField: EditText
    private lateinit var barsSwitch: android.widget.Switch
    private var soundSwitch: android.widget.Switch? = null
    private lateinit var micSwitch: android.widget.Switch
    private lateinit var motionSwitch: android.widget.Switch
    private lateinit var dotSwitch: android.widget.Switch
    private lateinit var shakeSwitch: android.widget.Switch
    private var updatingOptions = false

    private val recordConsent =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            if (consentGranted(result.resultCode, result.data)) {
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
            renderPanel()
        }

    private val recordStatusReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            status.text = statusTextFor(
                state = intent.getStringExtra(ScreenRecordService.EXTRA_STATE),
                current = status.text,
                remainingSec = intent.getIntExtra(ScreenRecordService.EXTRA_REMAINING_SEC, -1),
                soundMissing = intent.getBooleanExtra(ScreenRecordService.EXTRA_SOUND_MISSING, false)
            )
            renderPanel()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val diagnosticsBtn = Button(this).apply {
            text = "Diagnostics"
            setOnClickListener { showDiagnostics() }
        }
        val backBtn = Button(this).apply {
            text = "\u2190"
            contentDescription = "Back to the clips"
            setOnClickListener { finish() }
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(backBtn)
            addView(TextView(this@ScreenRecordActivity).apply {
                text = "bidik " + BuildConfig.VERSION_NAME
                textSize = 20f
                setPadding(24, 8, 8, 8)
                gravity = Gravity.CENTER_VERTICAL
            }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(diagnosticsBtn)
        }
        status = TextView(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(24, 8, 24, 8) }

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
                    renderPanel()
                }
            }
            row.addView(sw, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { rightMargin = 24 })
            return row to sw
        }

        val optionsBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        delaySlider = android.widget.SeekBar(this).apply {
            max = RecordOptions.DELAY_CHOICES.size - 1
        }
        delayField = secondsField { RecordOptions.setDelaySeconds(this, it) }
        autoStopSlider = android.widget.SeekBar(this).apply {
            max = RecordOptions.AUTOSTOP_CHOICES.size - 1
        }
        autoStopField = secondsField { RecordOptions.setAutoStopSeconds(this, it) }
        delaySlider.setOnSeekBarChangeListener(sliderListener { step ->
            RecordOptions.setDelaySeconds(this, RecordOptions.DELAY_CHOICES[step])
            renderPanel()
        })
        autoStopSlider.setOnSeekBarChangeListener(sliderListener { step ->
            RecordOptions.setAutoStopSeconds(this, RecordOptions.AUTOSTOP_CHOICES[step])
            renderPanel()
        })
        optionsBox.addView(valueRow("Start delay", delaySlider, delayField))
        optionsBox.addView(valueRow("Auto-stop", autoStopSlider, autoStopField))
        val (barsRow, barsSw) = optionSwitch("Hide system bars") {
            RecordOptions.setBarsHidden(this@ScreenRecordActivity, it)
        }
        barsSwitch = barsSw
        optionsBox.addView(barsRow)
        if (RecordOptions.soundSupported()) {
            val (row, sw) = optionSwitch("Game sound") {
                RecordOptions.setSoundEnabled(this@ScreenRecordActivity, it)
            }
            soundSwitch = sw
            optionsBox.addView(row)
        }
        val (micRow, micSw) = optionSwitch("Microphone") {
            RecordOptions.setMicEnabled(this@ScreenRecordActivity, it)
        }
        micSwitch = micSw
        optionsBox.addView(micRow)
        val (motionRow, motionSw) = optionSwitch("Motion log (CSV sidecar)") {
            RecordOptions.setMotionEnabled(this@ScreenRecordActivity, it)
        }
        motionSwitch = motionSw
        optionsBox.addView(motionRow)
        val (dotRow, dotSw) = optionSwitch("Motion dot in the video") {
            RecordOptions.setDotEnabled(this@ScreenRecordActivity, it)
        }
        dotSwitch = dotSw
        optionsBox.addView(dotRow)
        val (shakeRow, shakeSw) = optionSwitch("Handycam shake") {
            RecordOptions.setShakeEnabled(this@ScreenRecordActivity, it)
        }
        shakeSwitch = shakeSw
        optionsBox.addView(shakeRow)

        recordBtn = Button(this).apply {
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

        panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(TextView(this@ScreenRecordActivity).apply {
                text = "Screen recording"
                textSize = 16f
                setPadding(24, 24, 24, 4)
            })
            addView(optionsBox)
            addView(android.widget.Space(this@ScreenRecordActivity).apply {
                minimumHeight = (28 * resources.displayMetrics.density).toInt()
            })
            addView(recordBtn, LinearLayout.LayoutParams(-1, -2).apply {
                leftMargin = 24
                rightMargin = 24
            })
        }
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(panel)
        }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(header)
            addView(status)
            addView(ScrollView(this@ScreenRecordActivity).apply { addView(column) },
                LinearLayout.LayoutParams(-1, 0, 1f))
        }
        setContentView(content)
        DiagLog.log(this, "screen_record", "open")

        val filter = IntentFilter(ScreenRecordService.ACTION_STATUS)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(recordStatusReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("DEPRECATION")
            registerReceiver(recordStatusReceiver, filter)
        }
        renderPanel()
    }

    /**
     * Android requires the RECORD_AUDIO runtime grant for app-sound capture
     * too, so it is asked before the consent prompt whenever a sound option
     * is on. A decline means video-only, which the service says visibly.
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
        val wantsAudio = wantsAudio(
            RecordOptions.soundEnabled(this),
            RecordOptions.micEnabled(this)
        )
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

    /** The record button doubles as the stop control while a session runs. */
    internal fun renderPanel() {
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
    }

    /** The panel, so a test can see that nothing leaves it hidden. */
    internal fun panelView(): LinearLayout = panel
    internal fun statusView(): TextView = status

    private fun showDiagnostics() {
        val view = ScrollView(this).apply {
            addView(TextView(this@ScreenRecordActivity).apply {
                text = DiagLog.header(this@ScreenRecordActivity) + "\n\n" +
                    DiagLog.tail(this@ScreenRecordActivity)
                setPadding(24, 16, 24, 16)
                typeface = android.graphics.Typeface.MONOSPACE
                textSize = 11f
            })
        }
        android.app.AlertDialog.Builder(this)
            .setTitle("Diagnostics (no keys, no message or page contents)")
            .setView(view)
            .setPositiveButton("Close", null)
            .show()
    }

    /**
     * One line for a value option: its label, its slider, and the number it
     * is set to. The field is a boxed cell inside the row's right padding,
     * so it cannot drift below the slider or run past the panel.
     */
    private fun valueRow(label: String, slider: android.widget.SeekBar, field: EditText) =
        LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(24, 6, 24, 6)
            addView(TextView(this@ScreenRecordActivity).apply {
                text = label
                textSize = 14f
            }, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { rightMargin = 10 })
            addView(slider, LinearLayout.LayoutParams(0, -2, 1f))
            addView(field, LinearLayout.LayoutParams(dp(64), -2).apply { leftMargin = 10 })
            addView(TextView(this@ScreenRecordActivity).apply {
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
                renderPanel()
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
                seekBar: android.widget.SeekBar?, progress: Int, fromUser: Boolean
            ) {
                if (sliderStepApplies(fromUser, updatingOptions)) onStep(progress)
            }

            override fun onStartTrackingTouch(seekBar: android.widget.SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: android.widget.SeekBar?) {}
        }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    override fun onDestroy() {
        super.onDestroy()
        unregisterReceiver(recordStatusReceiver)
    }

    companion object {
        fun intent(context: Context): Intent = Intent(context, ScreenRecordActivity::class.java)

        /** Consent starts a recording only when the dialog said yes and handed back a token. */
        internal fun consentGranted(resultCode: Int, data: Intent?): Boolean =
            resultCode == RESULT_OK && data != null

        /** The line the screen shows for a service status broadcast. */
        internal fun statusTextFor(
            state: String?,
            current: CharSequence,
            remainingSec: Int,
            soundMissing: Boolean
        ): CharSequence = when (state) {
            ScreenRecordService.STATE_STARTING ->
                if (remainingSec > 0) {
                    "recording starts in ${remainingSec}s - switch to the screen to share"
                } else {
                    "preparing the recorder..."
                }
            ScreenRecordService.STATE_RECORDING ->
                if (soundMissing) {
                    "recording without the sound you chose (see the notification)"
                } else {
                    "recording the screen... stop from the notification or here"
                }
            ScreenRecordService.STATE_SAVED -> "recording saved on this phone"
            ScreenRecordService.STATE_FAILED -> "screen recording failed or was empty"
            ScreenRecordService.STATE_CANCELED -> "recording canceled before it started"
            else -> current
        }

        /** Whether the chosen options need the microphone permission. */
        internal fun wantsAudio(sound: Boolean, mic: Boolean): Boolean = sound || mic

        /** A slider change counts only when a person moved it, not when the screen set it. */
        internal fun sliderStepApplies(fromUser: Boolean, updating: Boolean): Boolean =
            fromUser && !updating
    }
}
