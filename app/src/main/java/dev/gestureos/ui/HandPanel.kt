package dev.gestureos.ui

import android.net.Uri
import android.os.SystemClock
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.view.TransformExperimental
import dev.gestureos.R
import dev.gestureos.camera.TrackingFrame
import dev.gestureos.cursor.*
import dev.gestureos.databinding.ActivityMainBinding
import dev.gestureos.recognition.RecognitionSettings
import java.util.Locale
import kotlin.math.ln
import kotlin.math.pow

/** Edits a draft. Saving is explicit, even after completing the guided exercise. */
@androidx.annotation.OptIn(TransformExperimental::class)
class HandPanel(private val panel: SettingsPanel, private val binding: ActivityMainBinding,
                private val save: (CursorConfig) -> Unit, private val home: () -> Unit,
                private val advanced: (CursorConfig) -> Unit) {
    private val activity = panel.activity
    private val sliders = mutableListOf<(Float) -> Unit>()
    private var draft = CursorSettings.load(activity)
    private var preview = PointerTracker(draft)
    private var click = CursorStateMachine(draft)
    private var fit: HandCalibration? = null
    private var status: TextView? = null
    private var hint: TextView? = null
    private var accepted = false
    private val steps = activity.resources.getStringArray(R.array.hand_steps)
    private var lastText = 0L
    private val export = activity.registerForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        if (uri != null) write(uri,ProfileCodec.encode(draft))
    }
    private val load = activity.registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) read(uri)
    }
    private fun message(res: Int) = Toast.makeText(activity,res,Toast.LENGTH_LONG).show()

    private fun write(uri: Uri, value: String) {
        Thread {
            val ok = runCatching {
                checkNotNull(activity.contentResolver.openOutputStream(uri,"wt")).bufferedWriter().use { it.write(value) }
            }.isSuccess
            activity.runOnUiThread { message(if (ok) R.string.saved_ok else R.string.file_fail) }
        }.start()
    }
    private fun read(uri: Uri) {
        Thread {
            val config = runCatching {
                checkNotNull(activity.contentResolver.openInputStream(uri)).use { input ->
                    ProfileCodec.decode(input.readNBytes(2049).decodeToString())
                }
            }.getOrNull()
            activity.runOnUiThread {
                if (!activity.isDestroyed && config != null && binding.overlay.onEdit != null) edit(config)
                else message(R.string.file_fail)
            }
        }.start()
    }

    private fun values(c: CursorConfig) = with(c) {
        listOf(sensitivity,verticalSensitivity,100*offsetX,100*offsetY,acceleration,100*precisionGain,
            100*ln(15f/minCutoff)/ln(75f),100*deadZone,100*edgeInset,aimHistoryMs.toFloat(),
            100*region.width,100*region.height,50*(region.left+region.right),50*(region.top+region.bottom))
    }
    private fun set(index: Int, value: Float) = with(draft) {
        val x = (region.left+region.right)/2
        val y = (region.top+region.bottom)/2
        edit(when(index) {
            0 -> copy(sensitivity = value)
            1 -> copy(verticalSensitivity = value)
            2 -> copy(offsetX = value/100)
            3 -> copy(offsetY = value/100)
            4 -> copy(acceleration = value)
            5 -> copy(precisionGain = value/100)
            6 -> copy(minCutoff = (15f / 75f.pow(value/100)).coerceIn(0.2f,15f))
            7 -> copy(deadZone = value/100)
            8 -> copy(edgeInset = value/100)
            9 -> copy(aimHistoryMs = value.toLong())
            10 -> copy(region = regionAt(x,y,value/100,region.height))
            11 -> copy(region = regionAt(x,y,region.width,value/100))
            12 -> copy(region = regionAt(value/100,y,region.width,region.height))
            else -> copy(region = regionAt(x,value/100,region.width,region.height))
        })
    }

    private fun edit(c: CursorConfig) {
        draft = c
        syncMovement?.invoke(c.movement)
        preview = PointerTracker(c,RecognitionSettings.load(activity))
        click = CursorStateMachine(c)
        val values = values(c)
        sliders.forEachIndexed { i,render -> render(values[i]) }
        binding.overlay.imageBounds?.let { showRegion(it) }
    }

    private fun showRegion(bounds: CursorRect) {
        binding.overlay.setActiveRegion(bounds.region(draft.region))
        binding.overlay.travel = if (draft.movement == Movement.ABSOLUTE) bounds.region(draft.activeRegion) else null
    }

    fun open() {
        close()
        edit(CursorSettings.load(activity))
        panel.label(activity.getString(R.string.hand_help,CursorSettings.orientation(activity)))
        panel.button(R.string.hand_fit) { this.wizard() }
        panel.button(R.string.save_profile) { save(draft); home() }
        val relative = panel.toggle(R.string.cursor_relative,draft.movement == Movement.RELATIVE) {
            edit(draft.copy(movement = if (it) Movement.RELATIVE else Movement.ABSOLUTE))
        }
        fun preset(id: Int,c: CursorConfig) {
            panel.button(id) {
                edit(draft.copy(sensitivity = c.sensitivity,verticalSensitivity = c.verticalSensitivity,
                    minCutoff = c.minCutoff,beta = c.beta,derivativeCutoff = c.derivativeCutoff,
                    precisionGain = c.precisionGain,deadZone = c.deadZone,edgeInset = c.edgeInset,acceleration = c.acceleration))
            }
        }
        preset(R.string.precision,CursorSettings.precision)
        preset(R.string.balanced,CursorSettings.balanced)
        preset(R.string.fast,CursorSettings.fast)
        preset(R.string.fast_precise,CursorSettings.fastPrecise)
        panel.button(R.string.custom_profile) { edit(CursorSettings.load(activity)) }
        panel.button(R.string.reset_defaults) { edit(CursorSettings.balanced) }
        syncMovement = { relative.isChecked = it == Movement.RELATIVE }
        val lower = listOf(0.5f,0.5f,-30f,-30f,0f,25f,0f,0f,0f,0f,30f,30f,0f,0f)
        val upper = listOf(4f,4f,30f,30f,5f,100f,100f,3f,20f,200f,100f,100f,100f,100f)
        val step = listOf(0.05f,0.05f,1f,1f,0.1f,1f,1f,0.01f,1f,5f,1f,1f,1f,1f)
        val current = values(draft)
        val defaults = values(CursorSettings.balanced)
        activity.resources.getStringArray(R.array.sliders).forEachIndexed { i, name ->
            sliders.add(panel.slider(name,lower[i],upper[i],step[i],current[i],defaults[i]) { set(i,it) })
        }
        panel.label(R.string.profile_io)
        panel.button(R.string.export_profile) { export.launch("AirTouch-" + CursorSettings.orientation(activity) + ".txt") }
        panel.button(R.string.import_profile) { load.launch(arrayOf("text/plain","application/octet-stream")) }
        panel.button(R.string.save_profile) { save(draft); home() }
        panel.button(R.string.advanced) { home(); advanced(draft) }
        panel.button(R.string.back_home) { home() }
        binding.overlay.onEdit = { edit(draft.copy(region = it)) }
    }

    private var syncMovement: ((Movement) -> Unit)? = null
    fun close() {
        sliders.clear()
        syncMovement = null
        fit = null
        accepted = false
        binding.overlay.onEdit = null
        binding.overlay.travel = null
        binding.overlay.setActiveRegion(null)
        binding.cursorArea.guide = null
        binding.cursorArea.show(CursorResult())
    }

    private fun wizard() {
        close()
        fit = HandCalibration(draft)
        binding.studio.removeAllViews()
        binding.studioScroll.scrollTo(0,0)
        status = panel.label(steps.first(),true)
        hint = panel.label(R.string.hand_instructions)
        val wizard = checkNotNull(fit)
        panel.button(R.string.capture) {
            if (!wizard.capture(SystemClock.uptimeMillis())) hint?.setText(R.string.failed_fit)
            else {
                hint?.setText(R.string.hand_instructions)
                wizard.candidate?.let { edit(it) }
            }
            updateWizard(wizard)
        }
        panel.button(R.string.retry_last) {
            accepted = false
            wizard.retry(maxOf(0,wizard.index-1))
            click.reset()
            updateWizard(wizard)
        }
        panel.button(R.string.ready_save) {
            if (accepted) { save(checkNotNull(wizard.candidate)); home() }
            else message(R.string.failed_fit)
        }
        panel.button(R.string.hand_fit) { this.wizard() }
        panel.button(R.string.back_home) { home() }
        updateWizard(wizard)
    }
    private val center = CursorPoint(0.5f,0.5f)
    private fun updateWizard(wizard: HandCalibration) {
        binding.cursorArea.guide = wizard.target ?: center
        val error = wizard.error?.let { String.format(Locale.getDefault(),"%.1f%%",it*100) } ?: "—"
        status?.text = activity.getString(R.string.fit_progress,wizard.index+1,steps[wizard.index],wizard.progress,error)
    }

    fun interrupt() {
        fit?.sample(0,null)
        preview.reset()
        click.reset()
    }
    fun frame(frame: TrackingFrame, projection: PreviewProjection?) {
        val now = SystemClock.uptimeMillis()
        val at = frame.observedAtMs
        binding.overlay.imageBounds = projection?.visibleBounds
        projection?.visibleBounds?.let(::showRegion)
        val input = preview.update(frame.landmarks,frame.width,frame.height,at,now,handSide = frame.side)
        val wizard = fit
        val released = input.actionable && input.pose.pointing && (input.pose.pinchRatio ?: 0f) >= draft.pinchRelease
        if (wizard?.target != null) {
            val raw = if (released) frame.landmarks[8].let { CursorPoint(1f-it.x,it.y) } else null
            wizard.sample(at,raw)
            if (now-lastText > 120) { lastText = now; updateWizard(wizard) }
        }
        val result = if (input.actionable && wizard != null && wizard.target == null)
            click.update(input.pose,input.point,at,now) else click.suspendInteraction()
        if (result.clicked) {
            accepted = (result.position?.distance(center) ?: 1f) <= 0.075f
            hint?.setText(if (accepted) R.string.fit_passed else R.string.fit_failed)
        }
        binding.cursorArea.show(input.visual(result))
    }
}
