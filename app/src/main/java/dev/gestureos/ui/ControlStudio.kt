package dev.gestureos.ui

import android.app.AlertDialog
import android.os.SystemClock
import android.view.View
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.camera.view.TransformExperimental
import dev.gestureos.R
import dev.gestureos.camera.TrackingFrame
import dev.gestureos.cursor.CursorPoint
import dev.gestureos.cursor.CursorSettings
import dev.gestureos.databinding.ActivityMainBinding
import dev.gestureos.face.*
import dev.gestureos.interaction.InteractionModes
import dev.gestureos.service.SessionStats

/** The camera, emergency stop and preview stay attached while only the lower pane changes. */
@androidx.annotation.OptIn(TransformExperimental::class)
class ControlStudio(private val activity: ComponentActivity, private val b: ActivityMainBinding,
                    private val cursor: CursorUiController) {
    private enum class Page { HOME, HAND, EYES, MODE, MAPPING, PERFORMANCE, DIAGNOSTICS, PERMISSIONS, GAZE }
    private val titles = activity.resources.getStringArray(R.array.pages)
    private val names = activity.resources.getStringArray(R.array.input_names)
    private val instructions = activity.resources.getStringArray(R.array.eye_steps)
    private val panel = SettingsPanel(activity,b.studio)
    private val hand = HandPanel(panel,b,cursor::applyConfig,::home,cursor::showTuning)
    private val gaze = GazePanel(panel,b,{ open(Page.GAZE) },::home)
    private var page = Page.HOME
    val needsProjection get() = overlay && (page == Page.EYES || page == Page.DIAGNOSTICS)
    fun cancelExercise() { gaze.cancel() }
    private var eyeFit: EyeCalibration? = null
    private var eyeStatus: TextView? = null
    private var eyeData: TextView? = null
    private var times: TextView? = null
    private var overlay = false
    private var faceAt = -1L
    private var last = -1L
    private var handSeen = false
    private var reliable = false
    private var ready = VisionSession.profile(activity)
    private val back = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() { if (gaze.cancel()) open(Page.GAZE) else home() }
    }

    init {
        activity.onBackPressedDispatcher.addCallback(activity,back)
        b.menu.setOnClickListener {
            AlertDialog.Builder(activity).setTitle(R.string.app_name).setItems(titles) { _, i -> open(Page.entries[i]) }.show()
        }
        b.precisionTargets.setOnCheckedChangeListener { _, checked -> b.cursorArea.precision = checked }
        summary()
    }

    private fun home() { open(Page.HOME) }
    private fun message(id: Int) = Toast.makeText(activity,id,Toast.LENGTH_LONG).show()
    private fun summary() {
        val mode = VisionSession.plan.mode
        b.cursorArea.eyePreview = mode == InputMode.EYE_PREVIEW && page != Page.GAZE
        if (mode == InputMode.EYE_CONTROL) {
            val store = dev.gestureos.gaze.GazeStore(activity)
            val fit = store.model()
            val status = when {
                fit == null -> R.string.gaze_none
                !store.settings.visible -> R.string.need_gaze
                fit.error > .14f -> R.string.gaze_poor
                ready == null -> R.string.need_winks
                else -> R.string.gaze_ready
            }
            val method = if (store.method == dev.gestureos.gaze.EyeMethod.DIRECT) R.string.direct_gaze else R.string.relative_gaze
            b.summary.text = activity.getString(R.string.gaze_summary,activity.getString(method),
                if (reliable) "✓" else "…",activity.getString(status))
            return
        }
        val profile = if (CursorSettings.saved(activity,"active") == null) R.string.default_profile else R.string.hand_profile
        val handLabel = if (!mode.usesHand) "—" else if (handSeen) "✓" else "…"
        val faceLabel = if (!mode.usesFace) "—" else if (reliable) "✓" else "…"
        b.summary.text = activity.getString(R.string.home_summary,names[mode.ordinal],handLabel,faceLabel,
            activity.getString(profile,CursorSettings.orientation(activity)),
            activity.getString(if (ready != null) R.string.calibrated else R.string.uncalibrated))
    }
    private fun open(next: Page) {
        if (page == Page.GAZE) gaze.close()
        if (page == Page.HAND) hand.close()
        b.overlay.clear()
        if (eyeFit != null) VisionSession.select(activity,InputMode.HAND)
        eyeFit = null
        eyeStatus = null
        eyeData = null
        times = null
        page = next
        back.isEnabled = page != Page.HOME
        b.homeScroll.visibility = if (back.isEnabled) View.GONE else View.VISIBLE
        b.studioScroll.visibility = if (back.isEnabled) View.VISIBLE else View.GONE
        b.studio.removeAllViews()
        b.studioScroll.scrollTo(0,0)
        if (page != Page.HOME) panel.label(titles[page.ordinal],true)
        if (page != Page.HOME && page != Page.DIAGNOSTICS) InteractionModes.clear()
        when (page) {
            Page.HOME -> b.homeScroll.scrollTo(0,0)
            Page.HAND -> {
                VisionSession.select(activity,InputMode.HAND)
                b.precisionTargets.isChecked = false
                hand.open()
            }
            Page.EYES -> eyes()
            Page.GAZE -> gaze.show()
            Page.MODE -> modes()
            Page.MAPPING -> mapping()
            Page.PERFORMANCE -> {
                panel.label(R.string.performance_help)
                panel.button(R.string.settings) { b.tune.performClick() }
                panel.button(R.string.metrics_title) { open(Page.DIAGNOSTICS) }
            }
            Page.DIAGNOSTICS -> {
                panel.label(R.string.mode_timing)
                times = panel.label(SessionStats.summary())
                panel.button(R.string.metrics_reset) { b.resetMetrics.performClick(); times?.text = SessionStats.summary() }
                panel.button(R.string.metrics_copy) { b.copyMetrics.performClick() }
                eyeDiagnostics()
            }
            Page.PERMISSIONS -> {
                panel.label(R.string.privacy)
                panel.label(R.string.system_help)
                panel.button(R.string.app_settings) { b.appSettings.performClick() }
                panel.button(R.string.accessibility_settings) { b.accessibilitySettings.performClick() }
            }
        }
        if (page != Page.HOME && page != Page.HAND) panel.button(R.string.back_home,::home)
        summary()
    }

    private fun modes() {
        panel.label(activity.getString(R.string.input_mode_label,names[VisionSession.plan.mode.ordinal]))
        panel.label(R.string.mode_help)
        InputMode.entries.forEach { mode ->
            panel.button(names[mode.ordinal]) {
                if (mode == InputMode.EYE_CONTROL && dev.gestureos.gaze.GazeStore(activity).model() == null) {
                    open(Page.GAZE)
                } else if (VisionSession.select(activity,mode)) {
                    interrupt()
                    if (mode == InputMode.EYE_PREVIEW) open(Page.DIAGNOSTICS) else home()
                } else message(R.string.needs_eyes)
            }
        }
        panel.button(titles[Page.GAZE.ordinal]) { open(Page.GAZE) }
        panel.button(titles[Page.EYES.ordinal]) { open(Page.EYES) }
    }

    private fun eyeDiagnostics() {
        panel.toggle(R.string.overlay_eyes,overlay) {
            overlay = it
            if (!it) b.overlay.eyes(null) { x,y -> CursorPoint(x,y) }
        }
        eyeData = panel.label(R.string.no_face)
    }

    private fun eyes() {
        panel.label(R.string.eye_help)
        panel.button(R.string.eye_begin) {
            VisionSession.select(activity,InputMode.EYE_PREVIEW)
            eyeFit = EyeCalibration()
            eyeStatus?.text = instructions.first()
            summary()
        }
        eyeStatus = panel.label(if (ready == null) R.string.uncalibrated else R.string.calibrated)
        eyeDiagnostics()
        panel.button(R.string.eye_save) {
            val fit = eyeFit
            if (fit == null || fit.step != EyeStep.DONE) message(R.string.needs_eyes)
            else {
                val profile = fit.profile()
                if (profile == null) message(R.string.eye_retry)
                else {
                    VisionSession.calibrate(activity,profile)
                    ready = profile
                    eyeFit = null
                    message(R.string.saved_ok)
                    open(Page.MODE)
                }
            }
        }
        panel.button(R.string.eye_reset) {
            ready = null
            VisionSession.calibrate(activity,null)
            open(Page.EYES)
        }
    }

    private fun mapping() {
        panel.label(R.string.mapping_help)
        val current = VisionSession.shortcuts(activity)
        val twice = panel.toggle(R.string.right_double,current.doubleTap)
        val long = panel.toggle(R.string.right_long,current.longPress)
        val backAction = panel.toggle(R.string.left_back,current.back)
        val homeAction = panel.toggle(R.string.left_home,current.home)
        val pause = panel.toggle(R.string.both_pause,current.pause)
        val resume = panel.toggle(R.string.brow_resume,current.resume)
        val measured = panel.toggle(R.string.use_personal,current.minimumMs == 0L)
        var minimum = current.minimumMs.takeIf { it > 0 } ?: ready?.minimumMs ?: 200L
        var sustained = current.holdMs
        var interval = current.doubleMs
        var cooldown = current.cooldownMs
        panel.slider(activity.getString(R.string.wink_duration),180f,350f,10f,minimum.toFloat(),200f) {
            minimum = it.toLong()
            measured.isChecked = false
        }
        panel.slider(activity.getString(R.string.long_duration),700f,1200f,50f,sustained.toFloat(),800f) { sustained = it.toLong() }
        panel.slider(activity.getString(R.string.double_duration),450f,700f,25f,interval.toFloat(),550f) { interval = it.toLong() }
        panel.slider(activity.getString(R.string.cool_duration),300f,800f,25f,cooldown.toFloat(),400f) { cooldown = it.toLong() }
        panel.button(R.string.apply) {
            VisionSession.save(activity,Shortcuts(twice.isChecked,long.isChecked,backAction.isChecked,
                homeAction.isChecked,pause.isChecked,resume.isChecked,if (measured.isChecked) 0 else minimum,
                sustained,interval,cooldown))
            home()
        }
        panel.button(R.string.reset_defaults) { VisionSession.save(activity,Shortcuts()); open(Page.MAPPING) }
        panel.button(R.string.cursor_tune) { b.cursorTune.performClick() }
        panel.button(R.string.motion_tune) { b.tuneMotion.performClick() }
    }

    fun interrupt() {
        hand.interrupt()
        eyeFit?.interrupt()
        reliable = false
        handSeen = false
        faceAt = -1
        b.cursorArea.irisMotion = null
        b.overlay.clear()
        summary()
    }

    fun frame(frame: TrackingFrame, projection: PreviewProjection?) {
        val now = SystemClock.uptimeMillis()
        if (page == Page.HAND) hand.frame(frame,projection)
        handSeen = frame.landmarks.size == 21
        val sample = frame.face
        if (sample != null) {
            if (page == Page.GAZE) gaze.frame(sample,now)
            faceAt = sample.at
            val f = sample.face
            reliable = sample.count == 1 && f?.safe == true && now-faceAt in 0..200
            if (b.cursorArea.eyePreview) b.cursorArea.irisMotion =
                if (reliable && f != null && maxOf(f.right.blink,f.left.blink) < 0.45f)
                    CursorPoint((f.right.horizontal+f.left.horizontal)/2,(f.right.vertical+f.left.vertical)/2) else null
            if (now-faceAt in 0..200) eyeFit?.add(sample) else eyeFit?.interrupt()
            if (projection != null && needsProjection) {
                b.overlay.eyes(f) { x,y -> projection.transform.map(CursorPoint(x*frame.width,y*frame.height)) }
            }
            eyeFit?.let {
                eyeStatus?.text = activity.getString(R.string.eye_progress,instructions[it.step.ordinal],it.count,it.required)
            }
            if (f == null) eyeData?.setText(R.string.no_face)
            else {
                val right = ready?.right?.evidence(f.right) ?: f.right.blink
                val left = ready?.left?.evidence(f.left) ?: f.left.blink
                eyeData?.text = activity.getString(R.string.face_reading,f.right.ear,right,f.left.ear,left,
                    f.yaw,f.pitch,f.roll,activity.getString(if (reliable) R.string.suitable else R.string.unsuitable),
                    (f.right.horizontal+f.left.horizontal)/2,(f.right.vertical+f.left.vertical)/2,frame.faceFps,sample.costMs)
            }
        }
        if (!frame.plan.mode.usesFace || now-faceAt > 250) {
            reliable = false
            if (needsProjection) b.overlay.eyes(null) { x,y -> CursorPoint(x,y) }
        }
        if (now-last >= 250) {
            summary()
            times?.text = SessionStats.summary()
            last = now
        }
    }
}
