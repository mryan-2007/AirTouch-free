package dev.gestureos.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.Gravity
import android.view.ViewGroup
import android.view.WindowInsets
import android.widget.*
import androidx.activity.ComponentActivity
import androidx.core.graphics.withTranslation
import dev.gestureos.R
import dev.gestureos.cursor.CursorPoint
import dev.gestureos.face.*
import dev.gestureos.gaze.*

class GazeBoard(context: Context) : FrameLayout(context) {
    var onArea: ((Float,Float) -> Unit)? = null
    var onPaint: ((Canvas) -> Unit)? = null

    init {
        setWillNotDraw(false)
        isClickable = true
        keepScreenOn = true
        setBackgroundColor(Color.rgb(7,19,28))
    }

    override fun onApplyWindowInsets(insets: WindowInsets): WindowInsets {
        val bars = insets.getInsetsIgnoringVisibility(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
        setPadding(bars.left,bars.top,bars.right,bars.bottom)
        return insets
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        super.onLayout(changed,l,t,r,b)
        val width = (this.width-paddingLeft-paddingRight-1).toFloat()
        val height = (this.height-paddingTop-paddingBottom-1).toFloat()
        onArea?.invoke(width,height)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        canvas.withTranslation(paddingLeft.toFloat(),paddingTop.toFloat()) {
            onPaint?.invoke(this)
        }
    }
}

/** Full usable display. Both fitting and scoring are isolated from InteractionModes. */
class GazeExercise(
    private val context: ComponentActivity, private val store: GazeStore, extended: Boolean, quick: Boolean,
    private val validation: Boolean, private val stop: () -> Unit,
    private val finish: (GazeModel?,String?) -> Unit,
) {
    val view = GazeBoard(context)
    private val resources get() = context.resources
    private val exerciseRotation = store.rotation
    private val prior = store.model()
    private val settings = store.settings
    private val plan = VisionSession.plan
    private val fit = GazeCalibration(extended,quick,plan.eyes)
    private val provider = prior?.let {
        // The provider can score right winks locally. No decision leaves this exercise.
        GazeCursorProvider(it,store.method,settings,plan.copy(mode=InputMode.EYE_CONTROL,shortcuts=Shortcuts()))
    }
    private val density = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val quality = resources.getStringArray(R.array.gaze_quality)
    private val info = TextView(context).apply {
        setTextColor(Color.WHITE)
        textSize = 14f
        gravity = Gravity.CENTER
        setText(if (validation) R.string.score_tip else R.string.fit_tip)
    }
    private val tools = LinearLayout(context)
    private val strip = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        addView(info)
        addView(tools)
    }
    private var test: GazeAccuracy? = null
    private var point: CursorPoint? = null
    private var target = fit.targets.first()
    private var radius = 15*density
    private var w = 0f
    private var h = 0f
    private var ended = false

    init {
        view.onArea = ::layout
        view.onPaint = ::draw
        view.addView(strip,FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,ViewGroup.LayoutParams.WRAP_CONTENT))
        fun button(id: Int, action: () -> Unit) {
            tools.addView(Button(context).apply {
                setText(id)
                isAllCaps = false
                textSize = 12f
                setOnClickListener { action() }
            },LinearLayout.LayoutParams(0,ViewGroup.LayoutParams.WRAP_CONTENT,1f))
        }
        if (!validation) {
            button(R.string.gaze_retry) { fit.retry() }
            if (!quick) button(R.string.gaze_previous) { fit.retry(true); target = fit.targets[fit.index]; refresh() }
        }
        button(android.R.string.cancel) { finish(null,null) }
        button(R.string.stop_tracking) { finish(null,null); stop() }
    }

    private fun layout(width: Float, height: Float) {
        if (width <= 0 || height <= 0) return
        if (w > 0 && (w != width || h != height)) {
            ended = true
            view.post { if (view.isAttachedToWindow) finish(null,null) }
            return
        }
        w = width
        h = height
        if (validation && test == null) {
            val trial = GazeAccuracy(w,h)
            test = trial
            target = trial.target.point
            radius = trial.radius
        }
        refresh()
    }

    private fun refresh() {
        val cy = if (target.y >= .5f) .25f else .75f
        strip.translationY = (cy*h-strip.height/2).coerceIn(0f,maxOf(0f,h-strip.height))
        view.invalidate()
    }

    private fun draw(canvas: Canvas) {
        if (w <= 0) return
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 2*density
        paint.color = Color.rgb(104,235,195)
        canvas.drawCircle(target.x*w,target.y*h,radius,paint)
        paint.style = Paint.Style.FILL
        canvas.drawCircle(target.x*w,target.y*h,3*density,paint)
        point?.let {
            paint.style = Paint.Style.STROKE
            paint.color = GazeStore.color(settings)
            canvas.drawCircle(it.x*w,it.y*h,settings.radius*density,paint)
        }
    }

    fun frame(sample: FaceSample, now: Long) {
        if (ended || w <= 0) return
        if (exerciseRotation != store.rotation || VisionSession.plan !== plan) {
            finish(null,null)
            return
        }
        if (validation) {
            val trial = test ?: return
            val result = provider?.update(sample,now) ?: return
            point = result.cursor.position
            val before = trial.trials.size
            trial.add(result,sample.at)
            if (trial.done) {
                ended = true
                finish(null,report(trial))
                return
            }
            if (trial.trials.size != before) provider.interrupt()
            target = trial.target.point
            radius = trial.radius
            info.text = context.getString(R.string.score_progress,trial.trials.size+1,samples(trial.samples),
                resources.getStringArray(R.array.gaze_states)[result.status.ordinal])
        } else {
            fit.add(sample,now)
            if (fit.done) {
                ended = true
                val model = fit.result(w/h,prior,settings.head)
                finish(model,if (model == null) context.getString(R.string.gaze_fit_failed) else null)
                return
            }
            target = fit.targets[fit.index]
            info.text = context.getString(R.string.gaze_progress,fit.index+1,fit.targets.size,
                quality[fit.quality.ordinal],samples(fit.samples))
        }
        refresh()
    }

    private fun samples(n: Int) = resources.getQuantityString(R.plurals.gaze_samples,n,n)

    private fun report(a: GazeAccuracy): String {
        val summary = context.getString(R.string.score_result,a.median,a.p95,a.horizontal,a.vertical,
            100*a.horizontal/w,100*a.vertical/h,a.jitter,a.acquisition?.toInt() ?: -1,
            a.trials.count { it.acquiredMs != null },a.trials.count { it.hit },a.falseSelections)
        val detail = a.trials.joinToString("\n") {
            context.getString(R.string.score_row,it.target.point.x*w,it.target.point.y*h,
                it.predicted.x*w,it.predicted.y*h,it.dx,it.dy,if (it.target.large) "L" else "S")
        }
        return summary+"\n"+detail+"\n"+context.getString(R.string.score_help)
    }

    fun detach() {
        ended = true
        (view.parent as? ViewGroup)?.removeView(view)
    }
}
