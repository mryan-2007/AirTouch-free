package dev.gestureos.ui

import android.app.AlertDialog
import android.view.ViewGroup
import android.widget.Toast
import dev.gestureos.R
import dev.gestureos.cursor.CursorResult
import dev.gestureos.databinding.ActivityMainBinding
import dev.gestureos.face.*
import dev.gestureos.gaze.*
import dev.gestureos.service.TrackingPhase
import dev.gestureos.service.TrackingStore

@androidx.annotation.OptIn(androidx.camera.view.TransformExperimental::class)
class GazePanel(private val panel: SettingsPanel, private val b: ActivityMainBinding,
                private val refresh: () -> Unit, private val home: () -> Unit) {
    private val activity = panel.activity
    private val store = GazeStore(activity)
    private var exercise: GazeExercise? = null
    private var preview: GazeCursorProvider? = null
    private var draft = store.settings
    private fun text(id: Int) = activity.getString(id)
    private fun message(id: Int) = Toast.makeText(activity,id,Toast.LENGTH_LONG).show()

    fun cancel(): Boolean {
        val active = exercise ?: return false
        active.detach()
        exercise = null
        return true
    }

    fun close() {
        cancel()
        preview = null
        b.cursorArea.show(CursorResult())
        b.cursorArea.gazeStyle = null
    }

    fun frame(sample: FaceSample, now: Long) {
        val active = exercise
        if (active != null) active.frame(sample,now)
        else preview?.let { b.cursorArea.show(it.update(sample,now).cursor,sample.at) }
    }

    private fun update(s: GazeSettings) {
        draft = s
        b.cursorArea.gazeStyle = s
        preview = store.model()?.let { GazeCursorProvider(it,store.method,s,VisionSession.plan) }
        b.cursorArea.show(CursorResult())
    }

    private fun start(quick: Boolean = false, extended: Boolean = false, test: Boolean = false) {
        if (TrackingStore.status.value?.phase != TrackingPhase.RUNNING || activity.isInMultiWindowMode) {
            message(R.string.gaze_camera)
            return
        }
        if (test && !draft.visible) { message(R.string.need_gaze); return }
        store.settings = draft
        VisionSession.select(activity,InputMode.EYE_PREVIEW)
        val startedRotation = store.rotation
        val active = GazeExercise(activity,store,extended,quick,test,{ b.toggleCamera.performClick() }) { model, report ->
            cancel()
            refresh()
            if (model != null) {
                AlertDialog.Builder(activity).setTitle(R.string.save_profile)
                    .setMessage(quality(model)).setNegativeButton(android.R.string.cancel,null)
                    .setPositiveButton(R.string.save_profile) { _,_ ->
                        if (startedRotation == store.rotation) store.save(model) else message(R.string.need_gaze)
                        refresh()
                    }.show()
            } else if (report != null) {
                AlertDialog.Builder(activity).setMessage(report)
                    .setNeutralButton(R.string.relative_gaze) { _,_ -> store.method = EyeMethod.RELATIVE; refresh() }
                    .setNegativeButton(android.R.string.cancel,null)
                    .setPositiveButton(R.string.gaze_begin) { _,_ -> start() }.show()
            }
        }
        exercise = active
        activity.addContentView(active.view,ViewGroup.LayoutParams(-1,-1))
        active.view.requestApplyInsets()
    }

    private fun quality(model: GazeModel) = activity.getString(R.string.gaze_fit,100*model.error,
        text(if (model.fit.usesHead) R.string.head_fit else R.string.eye_fit),
        text(if (model.error>.14f) R.string.gaze_poor else R.string.gaze_verify))

    fun show() {
        VisionSession.select(activity,InputMode.EYE_PREVIEW)
        b.cursorArea.eyePreview = false
        val model = store.model()
        val method = store.method
        val direct = method == EyeMethod.DIRECT
        update(store.settings)
        panel.label(R.string.gaze_help)
        panel.label(model?.let(::quality) ?: text(R.string.gaze_none))
        panel.button(R.string.gaze_begin) { start() }
        panel.button(R.string.gaze_more) { start(extended=true) }
        if (model != null) {
            panel.button(R.string.gaze_quick) { start(quick=true) }
            panel.button(R.string.gaze_score) { start(test=true) }
            panel.button(R.string.gaze_enable) {
                if (!draft.visible) message(R.string.need_gaze) else {
                    store.settings = draft
                    VisionSession.select(activity,InputMode.EYE_CONTROL)
                    home()
                }
            }
        }
        panel.label(text(if (direct) R.string.direct_gaze else R.string.relative_gaze),true)
        panel.label(if (direct) R.string.direct_help else R.string.relative_help)
        panel.button(if (direct) R.string.relative_gaze else R.string.direct_gaze) {
            store.settings = draft
            store.method = if (direct) EyeMethod.RELATIVE else EyeMethod.DIRECT
            refresh()
        }
        panel.label(R.string.gaze_tuning)
        val names = activity.resources.getStringArray(R.array.gaze_presets)
        names.forEachIndexed { i,name ->
            panel.button(name) {
                GazeSettings.presets.getOrNull(i)?.let { store.settings = it }
                refresh()
            }
        }
        val labels = activity.resources.getStringArray(R.array.gaze_sliders)
        val defaults = GazeSettings()
        fun slider(i: Int, min: Float, max: Float, step: Float, read: (GazeSettings)->Float,
                   set: (Float)->GazeSettings) {
            panel.slider(labels[i],min,max,step,read(draft),read(defaults)) { update(set(it)) }
        }
        slider(0,.5f,2f,.05f,{it.gainX}) { draft.copy(gainX=it) }
        slider(1,.5f,2f,.05f,{it.gainY}) { draft.copy(gainY=it) }
        slider(2,-20f,20f,1f,{it.offsetX*100}) { draft.copy(offsetX=it/100) }
        slider(3,-20f,20f,1f,{it.offsetY*100}) { draft.copy(offsetY=it/100) }
        slider(4,.5f,2f,.05f,{it.response}) { draft.copy(response=it) }
        slider(5,0f,100f,1f,{it.smoothing*100}) { draft.copy(smoothing=it/100) }
        slider(6,0f,3f,.1f,{it.stabilization*100}) { draft.copy(stabilization=it/100) }
        if (!direct) {
            slider(7,2.5f,25f,.5f,{it.neutral*100}) { draft.copy(neutral=it/100) }
            slider(8,.2f,2f,.05f,{it.speed}) { draft.copy(speed=it) }
        }
        slider(9,0f,15f,1f,{it.edge*100}) { draft.copy(edge=it/100) }
        slider(10,0f,100f,5f,{it.head*100}) { draft.copy(head=it/100) }
        slider(11,.75f,1.25f,.05f,{it.wink}) { draft.copy(wink=it) }
        slider(12,6f,24f,1f,{it.radius}) { draft.copy(radius=it) }
        panel.toggle(R.string.gaze_visible,draft.visible) { update(draft.copy(visible=it)) }
        activity.resources.getStringArray(R.array.gaze_colors).forEachIndexed { i,name ->
            panel.button(name) { update(draft.copy(color=i)) }
        }
        panel.button(R.string.apply) { store.settings = draft; refresh() }
        panel.button(R.string.reset_defaults) { store.settings = defaults; refresh() }
        if (model != null) panel.button(R.string.gaze_delete) {
            AlertDialog.Builder(activity).setMessage(R.string.gaze_delete).setNegativeButton(android.R.string.cancel,null)
                .setPositiveButton(android.R.string.ok) { _,_ -> store.save(null); refresh() }.show()
        }
    }
}
