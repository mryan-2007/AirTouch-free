package dev.gestureos.ui

import android.app.Activity
import android.app.AlertDialog
import android.os.SystemClock
import android.text.InputType
import android.util.Log
import android.widget.EditText
import android.widget.SeekBar
import java.text.NumberFormat
import java.util.Locale
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.camera.view.TransformExperimental
import android.view.View
import android.widget.Button
import android.widget.CheckBox
import dev.gestureos.cursor.activeRegion
import dev.gestureos.cursor.Pointing
import dev.gestureos.cursor.Movement
import dev.gestureos.cursor.PointerTracker
import dev.gestureos.service.SessionStats
import dev.gestureos.R
import dev.gestureos.face.HybridControl
import dev.gestureos.face.InputMode
import dev.gestureos.gaze.*
import dev.gestureos.face.VisionSession
import dev.gestureos.face.Decision
import dev.gestureos.interaction.SystemAction
import dev.gestureos.camera.TrackingFrame
import dev.gestureos.cursor.CursorSettings
import dev.gestureos.cursor.CursorConfig
import dev.gestureos.cursor.CursorRect
import dev.gestureos.cursor.CursorResult
import dev.gestureos.cursor.CursorStateMachine
import dev.gestureos.databinding.ActivityMainBinding
import dev.gestureos.recognition.RecognitionConfig

/** Main-thread UI adapter; recognition/mapping/timing remain pure Kotlin. */
@androidx.annotation.OptIn(TransformExperimental::class)
class CursorUiController(
    private val activity: Activity,
    private val binding: ActivityMainBinding,
    private val onModeRequested: (Boolean) -> Unit,
    private val onTuning: () -> Unit,
    private val onPartialTracking: (Boolean) -> Unit,
) {
    private var config = CursorSettings.load(activity)
    private var machine = CursorStateMachine(config)
    private var recognition = RecognitionConfig()
    private var pointer = PointerTracker(config)
    private var lastText = 0L
    private var lastLatency = 0L
    private var hybrid = HybridControl(config,VisionSession.plan)
    private var decision = Decision()
    private var gaze: GazeCursorProvider? = null
    private var gazeAt = -1L
    private var gazeState = GazeStatus.LOST
    private var enabled = false
    private var renderingEnabled = false
    private var enabledAt = 0L
    private val latencies = ArrayDeque<Long>()
    private var lastState: String? = null

    init {
        binding.cursorEnabled.isChecked = false
        binding.cursorEnabled.isEnabled = false
        binding.cursorEnabled.setOnCheckedChangeListener { _, value ->
            if (!renderingEnabled) onModeRequested(value)
        }
        binding.cursorTune.setOnClickListener { showTuning() }
        binding.cursorArea.onGeometryChanged = { resetTracking() }
        binding.cursorArea.onSelection = { target, count ->
            binding.cursorFeedback.text = activity.getString(R.string.cursor_selected, target, count)
            Log.i("GestureOSCursor", "Selected target=$target; total=$count")
        }
        binding.cursorArea.onCursorDraw = { latency ->
            if (enabled && latency in 0..2000) {
                latencies.addLast(latency)
                if (latencies.size > 30) latencies.removeFirst()
                val now = SystemClock.uptimeMillis()
                if (now - lastLatency >= 250) {
                    lastLatency = now
                    binding.cursorLatency.text = activity.getString(R.string.cursor_latency, latency, latencies.average())
                }
            }
        }
    }

    fun cameraReady(recognition: RecognitionConfig) {
        if (this.recognition != recognition) {
            this.recognition = recognition
            pointer = PointerTracker(config, recognition)
        }
        binding.cursorEnabled.isEnabled = true
    }

    fun setEnabled(value: Boolean) {
        renderingEnabled = true
        binding.cursorEnabled.isChecked = value
        renderingEnabled = false
        if (enabled == value) return
        if (enabled) SessionStats.pointer(dev.gestureos.cursor.PointerSample())
        enabled = value
        enabledAt = SystemClock.uptimeMillis()
        resetTracking()
    }

    fun disable() {
        onModeRequested(false)
        setEnabled(false)
    }

    fun cameraStopped() { disable(); binding.cursorEnabled.isEnabled = false }

    fun resetTracking() {
        gaze = if (enabled) GazeStore(activity).provider() else null
        binding.cursorArea.gazeStyle = gaze?.settings
        binding.cursorFeedback.setText(if (gaze != null) R.string.gaze_prompt else R.string.cursor_help)
        gazeAt = -1
        pointer.reset()
        hybrid = HybridControl(config,VisionSession.plan)
        decision = Decision()
        machine.reset()
        latencies.clear()
        lastState = null
        binding.cursorArea.show(CursorResult())
        binding.overlay.setActiveRegion(null)
        binding.cursorStatus.setText(if (enabled) R.string.cursor_ready else R.string.cursor_off)
        binding.cursorLatency.setText(R.string.cursor_latency_idle)
    }

    fun expire(nowMs: Long) {
        if (!enabled) return
        gaze?.let {
            if (gazeAt >= 0 && nowMs-gazeAt > 300) {
                gazeAt = -1
                gazeState = GazeStatus.LOST
                render(it.interrupt().cursor)
            }
            return
        }
        val previous = pointer.sample
        val current = pointer.expire(nowMs)
        if (current != previous) {
            hybrid.interrupt()
            decision = Decision()
            SessionStats.pointer(current)
            render(current.visual(machine.suspendInteraction()))
        }
    }

    fun onFrame(frame: TrackingFrame, projection: PreviewProjection?) {
        if (!enabled || frame.observedAtMs < enabledAt) return
        val start = SystemClock.elapsedRealtimeNanos()
        val now = SystemClock.uptimeMillis()
        if (frame.plan !== VisionSession.plan) return
        if (frame.plan.mode == InputMode.EYE_CONTROL) {
            val value = gaze?.update(frame.face,now) ?: return
            gazeAt = frame.observedAtMs
            gazeState = value.status
            decision = value.decision
            SessionStats.gaze(value, SystemClock.elapsedRealtimeNanos()-start)
            feedback(value.cursor,frame.observedAtMs)
            return
        }
        val input = pointer.update(frame.landmarks, frame.width, frame.height,
            frame.observedAtMs, now, frame.patch, frame.side)
        if (frame.plan !== VisionSession.plan) return
        val previousLock = decision.lock
        decision = hybrid.update(input,frame.face,frame.observedAtMs,now)
        if (previousLock != null && decision.lock == null && input.actionable) {
            pointer.resumeFrom(previousLock)
            decision = decision.copy(allowed = false)
        }
        val click = if (decision.allowed && decision.pinch && input.actionable && input.motion == dev.gestureos.motion.MotionPose.NONE) {
            machine.update(input.pose, input.point, frame.observedAtMs, now)
        } else machine.suspendInteraction()
        val display = if (decision.allowed && !decision.pinch && input.pose.pointing)
            CursorResult(dev.gestureos.cursor.CursorState.POINTING, input.point) else click
        val result = decision.visual(pointer.sample.visual(display))
        SessionStats.pointer(input, SystemClock.elapsedRealtimeNanos() - start)
        binding.overlay.setActiveRegion(if (config.movement == Movement.ABSOLUTE)
            projection?.visibleBounds?.region(config.activeRegion) else null)
        feedback(result,frame.observedAtMs)
    }

    private fun feedback(result: CursorResult, at: Long) {
        render(result,at)
        if (decision.paused) binding.cursorFeedback.setText(R.string.face_paused)
        else if (decision.action != null && decision.action != SystemAction.TAP) {
            binding.cursorFeedback.text = activity.getString(R.string.practice_action, decision.action?.name)
        } else if (result.clicked && result.position != null) {
            if (!binding.cursorArea.select(result.position)) {
                binding.cursorFeedback.setText(R.string.cursor_missed)
                Log.i("GestureOSCursor", "Selection outside targets")
            }
        }
    }

    private fun render(result: CursorResult, frameAtMs: Long? = null) {
        binding.cursorArea.show(result, frameAtMs)
        val now = SystemClock.uptimeMillis()
        if (now - lastText < 150 && lastState == result.state.name) return
        lastText = now
        val position = result.position?.let { activity.getString(R.string.cursor_position, it.x * 100, it.y * 100) }
            ?: activity.getString(R.string.cursor_hidden)
        val ratio = result.pinchRatio?.let { activity.getString(R.string.cursor_ratio, it) } ?: "—"
        if (gaze != null) {
            binding.cursorStatus.text = activity.getString(R.string.gaze_state,
                activity.resources.getStringArray(R.array.gaze_states)[gazeState.ordinal],position)
            lastState = result.state.name
            return
        }
        binding.cursorStatus.text = activity.getString(R.string.cursor_status, pointer.sample.state.name + " · " + result.state.name, position, ratio,
            (result.progress * 100).toInt(), activity.getString(if (result.armed) R.string.cursor_armed else R.string.cursor_not_armed))
        if (result.state.name != lastState) {
            lastState = result.state.name
            Log.d("GestureOSCursor", "State=${result.state}; armed=${result.armed}")
        }
    }

    fun applyConfig(updated: CursorConfig) {
        config = updated
        machine = CursorStateMachine(config)
        pointer = PointerTracker(config, recognition)
        CursorSettings.save(activity, config)
        onPartialTracking(config.partialTracking)
        resetTracking()
    }

    fun showTuning(config: CursorConfig = this.config) {
        disable()
        onTuning()
        val content = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            val padding = (20 * resources.displayMetrics.density).toInt()
            setPadding(padding, padding, padding, padding)
            addView(TextView(context).apply { setText(R.string.cursor_tuning_help) })
        }
        val presets = LinearLayout(activity).also { content.addView(it) }
        fun toggle(label: Int, initial: Boolean) = CheckBox(activity).apply {
            setText(label)
            isChecked = initial
            content.addView(this)
        }
        val relative = toggle(R.string.cursor_relative, config.movement == Movement.RELATIVE)
        val relaxed = toggle(R.string.cursor_relaxed, config.pointing == Pointing.RELAXED)
        val partial = toggle(R.string.cursor_partial, config.partialTracking)
        var group = content
        // Numeric keyboard input uses ASCII digits. Accept either decimal separator on paste.
        val numbers = NumberFormat.getNumberInstance(Locale.ROOT).apply {
            isGroupingUsed = false
            maximumFractionDigits = 6
        }
        fun field(label: Int, value: Number): EditText {
            val input = EditText(activity).apply {
                id = android.view.View.generateViewId()
                inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
                setSingleLine(); setText(numbers.format(value)); contentDescription = activity.getString(label)
            }
            group.addView(TextView(activity).apply { setText(label); labelFor = input.id })
            group.addView(input)
            return input
        }
        val sensitivity = field(R.string.cursor_sensitivity_label, config.sensitivity)
        val vertical = field(R.string.cursor_vertical, config.verticalSensitivity)
        val acceleration = field(R.string.cursor_acceleration, config.acceleration)
        val smoothing = SeekBar(activity).apply {
            id = View.generateViewId()
            max = 100
            contentDescription = activity.getString(R.string.cursor_smoothing_label)
        }
        group.addView(TextView(activity).apply { setText(R.string.cursor_smoothing_label); labelFor = smoothing.id })
        group.addView(smoothing)
        val persistence = field(R.string.cursor_persistence, config.persistenceMs)
        val entry = field(R.string.cursor_entry_label, config.pinchEntry)
        val deadZone = field(R.string.cursor_dead_zone_label, config.deadZone)
        val advanced = toggle(R.string.advanced, false)
        group = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            content.addView(this)
        }
        advanced.setOnCheckedChangeListener { _, checked -> group.visibility = if (checked) View.VISIBLE else View.GONE }
        val minimum = field(R.string.cursor_minimum, config.minCutoff)
        fun showCutoff(hz: Float) {
            smoothing.progress = (100 * ln(15f / hz) / ln(75f)).roundToInt()
        }
        showCutoff(config.minCutoff)
        smoothing.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar: SeekBar, progress: Int, fromUser: Boolean) {
                if (fromUser) minimum.setText(numbers.format(15.0 / 75.0.pow(progress / 100.0)))
            }
            override fun onStartTrackingTouch(bar: SeekBar) = Unit
            override fun onStopTrackingTouch(bar: SeekBar) = Unit
        })
        minimum.setOnFocusChangeListener { _, focused ->
            if (!focused) minimum.text.toString().replace(',', '.').toFloatOrNull()
                ?.takeIf { it in 0.2f..15f }?.let(::showCutoff)
        }
        val beta = field(R.string.cursor_beta, config.beta)
        val derivative = field(R.string.cursor_derivative, config.derivativeCutoff)
        val grace = field(R.string.cursor_grace, config.graceMs)
        fun preset(label: Int, c: CursorConfig) {
            presets.addView(Button(activity).apply {
                setText(label)
                isAllCaps = false
                textSize = 12f
                setOnClickListener {
                    sensitivity.setText(numbers.format(c.sensitivity))
                    vertical.setText(numbers.format(c.verticalSensitivity))
                    acceleration.setText(numbers.format(c.acceleration))
                    minimum.setText(numbers.format(c.minCutoff))
                    showCutoff(c.minCutoff)
                    beta.setText(numbers.format(c.beta))
                    derivative.setText(numbers.format(c.derivativeCutoff))
                    deadZone.setText(numbers.format(c.deadZone))
                }
            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        }
        preset(R.string.precision, CursorSettings.precision)
        preset(R.string.balanced, CursorSettings.balanced)
        preset(R.string.fast, CursorSettings.fast)
        val left = field(R.string.cursor_left_label, config.region.left)
        val top = field(R.string.cursor_top_label, config.region.top)
        val right = field(R.string.cursor_right_label, config.region.right)
        val bottom = field(R.string.cursor_bottom_label, config.region.bottom)
        val release = field(R.string.cursor_release_label, config.pinchRelease)
        val arm = field(R.string.cursor_arm_label, config.pointArmMs)
        val debounce = field(R.string.cursor_debounce_label, config.pinchDebounceMs)
        val confirm = field(R.string.cursor_confirm_label, config.pinchConfirmMs)
        val releaseMs = field(R.string.cursor_release_ms_label, config.releaseMs)
        val cooldown = field(R.string.cursor_cooldown_label, config.clickCooldownMs)
        val dialog = AlertDialog.Builder(activity).setTitle(R.string.cursor_tune)
            .setView(ScrollView(activity).apply { addView(content) })
            .setNegativeButton(android.R.string.cancel, null)
            .setNeutralButton(R.string.reset_defaults) { _, _ -> applyConfig(CursorSettings.balanced) }
            .setPositiveButton(R.string.apply, null).create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                fun EditText.number() = text.toString().replace(',', '.').toFloat()
                val updated = runCatching {
                    config.copy(sensitivity = sensitivity.number(), verticalSensitivity = vertical.number(),
                        movement = if (relative.isChecked) Movement.RELATIVE else Movement.ABSOLUTE,
                        pointing = if (relaxed.isChecked) Pointing.RELAXED else Pointing.STRICT,
                        partialTracking = partial.isChecked, acceleration = acceleration.number(),
                        minCutoff = minimum.number(), beta = beta.number(), derivativeCutoff = derivative.number(),
                        persistenceMs = persistence.text.toString().toLong(), graceMs = grace.text.toString().toLong(),
                        deadZone = deadZone.number(),
                        region = CursorRect(left.number(), top.number(), right.number(), bottom.number()),
                        pinchEntry = entry.number(), pinchRelease = if (release.number() == config.pinchRelease)
                            maxOf(release.number(), entry.number() + 0.1f) else release.number(),
                        pointArmMs = arm.text.toString().toLong(), pinchDebounceMs = debounce.text.toString().toLong(),
                        pinchConfirmMs = confirm.text.toString().toLong(), releaseMs = releaseMs.text.toString().toLong(),
                        clickCooldownMs = cooldown.text.toString().toLong())
                }.getOrNull()
                if (updated == null) sensitivity.error = activity.getString(R.string.invalid_settings)
                else { applyConfig(updated); dialog.dismiss() }
            }
        }
        dialog.show()
    }
}
