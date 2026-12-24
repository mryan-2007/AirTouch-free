package dev.gestureos.gaze

import dev.gestureos.cursor.*
import dev.gestureos.face.*
import kotlin.math.*

enum class EyeMethod { DIRECT, RELATIVE }

data class GazeSettings(
    val gainX: Float = 1f, val gainY: Float = 1f, val offsetX: Float = 0f, val offsetY: Float = 0f,
    val response: Float = 1f, val smoothing: Float = .62f, val stabilization: Float = .009f,
    val neutral: Float = .09f, val speed: Float = .85f, val edge: Float = .11f,
    val head: Float = 1f, val wink: Float = 1f, val radius: Float = 11f,
    val color: Int = 0, val visible: Boolean = true,
) {
    init {
        require(gainX in .5f..2f && gainY in .5f..2f && offsetX in -.2f.. .2f && offsetY in -.2f.. .2f)
        require(response in .5f..2f && smoothing in 0f..1f && stabilization in 0f.. .03f)
        require(neutral in .025f.. .25f && speed in .2f..2f && edge in 0f.. .15f && head in 0f..1f)
        require(wink in .75f..1.25f && radius in 6f..24f && color in 0..2)
    }
    fun encode() = listOf(gainX,gainY,offsetX,offsetY,response,smoothing,stabilization,
        neutral,speed,edge,head,wink,radius,color,visible).joinToString("|")
    companion object {
        fun decode(s: String?) = runCatching {
            val v = checkNotNull(s).split('|')
            require(v.size == 15)
            val a = v.take(13).map(String::toFloat)
            GazeSettings(a[0],a[1],a[2],a[3],a[4],a[5],a[6],a[7],a[8],a[9],a[10],a[11],a[12],
                v[13].toInt(),v[14].toBooleanStrict())
        }.getOrDefault(GazeSettings())
        val presets = listOf(GazeSettings(),GazeSettings(response=1.6f,smoothing=.35f,speed=1.35f),
            GazeSettings(smoothing=.82f,stabilization=.012f,speed=.5f,neutral=.12f),
            GazeSettings(gainX=1.4f,gainY=1.4f,neutral=.06f,response=1.3f))
    }
}

class EyeMotion(private val method: EyeMethod, private val s: GazeSettings) {
    private val filter = OneEuroFilter(CursorConfig(minCutoff=2.6f-2.3f*s.smoothing,
        beta=3.5f*s.response,deadZone=s.stabilization))
    private var last = -1L
    private var previous: CursorPoint? = null
    private var spike: CursorPoint? = null
    var position: CursorPoint? = null
        private set

    fun freeze() {
        last = -1
        previous = null
        spike = null
        filter.reset()
    }

    fun move(p: CursorPoint, at: Long): CursorPoint? {
        if (!p.finite() || at <= last) return null
        val old = position
        val raw = previous
        if (raw != null && raw.distance(p) > .23f && (spike?.distance(p) ?: 1f) > .13f) {
            spike = p
            return null
        }
        spike = null
        previous = p
        val dt = if (last < 0) 0f else (at-last).coerceIn(0L,130L)*.001f
        last = at
        val input = CursorPoint(.5f+(p.x-.5f)*s.gainX+s.offsetX,.5f+(p.y-.5f)*s.gainY+s.offsetY)
        if (method == EyeMethod.DIRECT) {
            fun edge(a: Float): Float {
                val u = (a-.5f)*2
                return .5f + u*.5f*(1+s.edge*4*u*u)
            }
            val target = CursorPoint(edge(input.x),edge(input.y)).clamped()
            val filtered = filter.update(target,at,target)
            // Bounded reacquisition, including the first frame after a closure.
            val limit = if (dt == 0f) .055f else min(.32f,dt*4*s.response)
            position = if (old != null && old.distance(filtered) > limit) {
                val fraction = limit/old.distance(filtered)
                CursorPoint(old.x+(filtered.x-old.x)*fraction,old.y+(filtered.y-old.y)*fraction)
            } else filtered
        } else {
            val filtered = filter.update(input,at)
            fun velocity(rawAxis: Float, axis: Float): Float {
                if (abs(rawAxis-.5f) <= s.neutral || (rawAxis-.5f)*(axis-.5f) <= 0) return 0f
                val u = ((abs(axis-.5f)-s.neutral)/(.4f-s.neutral-s.edge*.5f)).coerceIn(0f,1f)
                return sign(axis-.5f)*u.pow(1.5f)*s.speed
            }
            val base = old ?: CursorPoint(.5f,.5f)
            val vx = velocity(input.x,filtered.x)
            val vy = velocity(input.y,filtered.y)
            val delta = dt*s.speed/max(s.speed,hypot(vx,vy))
            position = CursorPoint(base.x+vx*delta,base.y+vy*delta).clamped()
        }
        return position
    }
}

enum class GazeStatus { LOST, RECENTER, MOVING, STEADY, LOCKED, PAUSED }
data class GazeOutput(val cursor: CursorResult = CursorResult(CursorState.TRACKING_LOST),
                      val decision: Decision = Decision(false,false), val status: GazeStatus = GazeStatus.LOST)

/** Sole eye-mode input. No hand observation, hand loss timer or hand gesture feeds this provider. */
class GazeCursorProvider(private val model: GazeModel, val method: EyeMethod,
                         val settings: GazeSettings, plan: VisionPlan) {
    private val lids = plan.eyes
    private val wink = lids?.let {
        val minimum = plan.shortcuts.minimumMs.takeIf { ms -> ms > 0 } ?: it.minimumMs
        WinkEngine(it,plan.shortcuts.copy(minimumMs=(minimum/settings.wink).toLong().coerceIn(180,350)))
    }
    private val motion = EyeMotion(method,settings)
    private var last = -1L
    private var validAt = -1L
    private var prior: Face? = null
    private var locked: CursorPoint? = null
    private var stableAt = -1L
    private var anchor: CursorPoint? = null
    private var stableAim: CursorPoint? = null
    private var raw: CursorPoint? = null
    private var closureAt = -1L
    private var freeze = false
    private var lockPose: GazeFeatures? = null
    private val clicks = model.error <= .14f && settings.visible && plan.mode == InputMode.EYE_CONTROL

    fun interrupt(state: GazeStatus = GazeStatus.LOST): GazeOutput {
        wink?.cancel()
        motion.freeze()
        locked = null
        lockPose = null
        stableAim = null
        anchor = null
        prior = null
        raw = null
        closureAt = -1
        validAt = -1
        freeze = false
        return GazeOutput(status=state)
    }

    fun update(sample: FaceSample?, now: Long): GazeOutput {
        val f = sample?.face ?: return interrupt()
        val at = sample.at
        if (sample.count != 1 || !settings.visible || at <= last || now-at !in 0..200 || !f.safe)
            return interrupt()
        val gap = last >= 0 && at-last > 190
        last = at
        if (gap || prior?.let { !f.continuous(it) } == true) interrupt()
        prior = f
        val pose = GazeFeatures.pose(f)
        if (!model.reference.supports(pose)) return interrupt(GazeStatus.RECENTER)
        if (lockPose?.supports(pose,.55f) == false) return interrupt()
        if (lids != null && ((lids.right.open(f.right) && !f.right.irisValid) ||
                (lids.left.open(f.left) && !f.left.irisValid))) return interrupt()
        val open = GazeFeatures.open(f,lids)
        val features = if (open) GazeFeatures.measure(f,lids) ?: return interrupt() else null
        val predicted = features?.let { model.predict(it,settings.head) }
        if (open && predicted == null) return interrupt(GazeStatus.RECENTER)
        if (!open && closureAt < 0) closureAt = at
        val aim = locked ?: stableAim?.takeIf { at-validAt in 0..190 || wink?.paused == true }
        // Let only continuous, bilateral closures reach the optional pause latch.
        val bilateral = lids != null && lids.right.evidence(f.right) >= .68f && lids.left.evidence(f.left) >= .68f
        val candidate = if (bilateral || wink?.paused == true) motion.position else aim
        val result = if (clicks) wink?.update(sample,candidate,now) else null
        locked = result?.locked
        if (locked != null && lockPose == null) lockPose = pose
        if (locked == null) lockPose = null
        if (result?.paused == true) {
            motion.freeze()
            stableAim = null
            anchor = null
            return GazeOutput(CursorResult(),Decision(false,false,paused=true),GazeStatus.PAUSED)
        }
        if (!open || locked != null || freeze) {
            motion.freeze()
            freeze = !open || locked != null
            if (open) closureAt = -1L
            anchor = null
            if (locked != null || open || at-validAt > 190) stableAim = null
            if (locked == null && !open && at-closureAt > 350) return GazeOutput()
            val decision = Decision(pinch=false,lock=locked,action=result?.action)
            val cursor = motion.position?.let { CursorResult(CursorState.POINTING,it) } ?: CursorResult()
            return GazeOutput(decision.visual(cursor),decision,
                if (locked != null) GazeStatus.LOCKED else GazeStatus.MOVING)
        }
        closureAt = -1
        val p = checkNotNull(predicted)
        val point = motion.move(p,at)
        if (point == null) {
            stableAim = null
            anchor = null
            wink?.cancel()
            return GazeOutput(CursorResult(CursorState.POINTING,motion.position),status=GazeStatus.MOVING)
        }
        val moving = anchor?.distance(point)?.let { it > .042f } != false ||
            raw?.distance(p)?.let { it > .095f } != false
        raw = p
        if (moving) {
            anchor = point
            stableAt = at
            wink?.cancel()
        }
        val stable = at-stableAt >= 145
        validAt = at
        stableAim = if (stable) point else null
        return GazeOutput(CursorResult(CursorState.POINTING,point,armed=stable && clicks && wink != null),
            status=if (stable) GazeStatus.STEADY else GazeStatus.MOVING)
    }
}
