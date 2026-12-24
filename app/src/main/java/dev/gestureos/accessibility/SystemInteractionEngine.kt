package dev.gestureos.accessibility

import dev.gestureos.face.Decision
import dev.gestureos.gaze.GazeOutput
import dev.gestureos.cursor.CursorConfig
import dev.gestureos.cursor.CursorPoint
import dev.gestureos.cursor.PointerSample
import dev.gestureos.cursor.CursorPose
import dev.gestureos.cursor.CursorResult
import dev.gestureos.cursor.CursorState
import dev.gestureos.interaction.ControlRequirements
import dev.gestureos.interaction.SystemAction
import dev.gestureos.motion.MotionConfig
import dev.gestureos.motion.MotionPose
import dev.gestureos.motion.MotionResult
import dev.gestureos.motion.MotionStateMachine
import dev.gestureos.recognition.Point3

enum class ActionOutcome { NONE, DISPATCHING, COMPLETED, CANCELLED, FAILED, UNAVAILABLE, INVALIDATED }
data class SystemActionRequest(val id: Long, val action: SystemAction, val position: CursorPoint, val createdAtMs: Long)
data class SystemInteractionUpdate(
    val cursor: CursorResult = CursorResult(),
    val motion: MotionResult = MotionResult(),
    val request: SystemActionRequest? = null,
    val waitingForDispatch: Boolean = false,
)

/** Coordinates existing pinch logic with motion gestures. No timer or callback can emit an action. */
class SystemInteractionEngine(private val config: CursorConfig, motionConfig: MotionConfig) {
    private val cursor = SystemCursorEngine(config)
    private val motion = MotionStateMachine(motionConfig, config)
    private var alignment: FrameAlignment? = null
    private var enabledAt = 0L
    private var lastFrameAt: Long? = null
    private var sequence = 0L
    private var tapId: Long? = null
    private var aim = CursorPoint(0.5f, 0.5f)
    private var previousPose = MotionPose.NONE
    private var previousWrist: Point3? = null
    var latest = SystemInteractionUpdate()
        private set
    var pending: SystemActionRequest? = null
        private set
    var outcome = ActionOutcome.NONE
        private set
    var lastAction: SystemAction? = null
        private set
    val enabled get() = cursor.enabled
    val tapOutcome get() = cursor.outcome

    fun enable(frame: FrameAlignment, rotation: Int, nowMs: Long, requirements: ControlRequirements): Boolean {
        disable()
        alignment = frame
        enabledAt = nowMs
        lastFrameAt = null
        outcome = ActionOutcome.NONE
        lastAction = null
        return cursor.enable(frame, rotation, nowMs, requirements)
    }

    fun disable() {
        invalidate()
        cursor.disable()
        alignment = null
    }

    private fun invalidate(lost: Boolean = false) {
        if (pending != null) outcome = ActionOutcome.INVALIDATED
        pending = null
        tapId = null
        cursor.suspendInteraction()
        motion.reset()
        previousPose = MotionPose.NONE
        previousWrist = null
        latest = SystemInteractionUpdate(cursor = CursorResult(if (lost) CursorState.TRACKING_LOST else CursorState.IDLE))
    }

    /** Gaze uses the same display generation and transport reservation, independent of hand state. */
    fun observeGaze(frame: FrameAlignment, gaze: GazeOutput, at: Long, now: Long,
                    transportBusy: Boolean): SystemInteractionUpdate {
        if (!enabled || frame != alignment) {
            disable()
            return latest
        }
        val previous = lastFrameAt
        if (at < enabledAt || now-at !in 0..200 || previous != null && at <= previous) return interrupt()
        lastFrameAt = at
        val d = gaze.decision
        val lock = d.lock
        val action = d.action
        val request = if (action != null && d.allowed && !d.paused && !action.isSwipe &&
            gaze.cursor.clicked && lock != null && lock.finite() && lock == lock.clamped() &&
            lock == gaze.cursor.position && previous != null && at-previous in 1..190 &&
            !transportBusy && pending == null) reserve(action,lock,now) else null
        latest = SystemInteractionUpdate(gaze.cursor,request=request,waitingForDispatch=transportBusy)
        return latest
    }

    /** Uncertain observations never enter the action machines. A fist may only clear the neutral latch. */
    fun observe(frame: FrameAlignment, input: PointerSample, palm: CursorPoint?, at: Long, now: Long,
                transportBusy: Boolean, decision: Decision = Decision()): SystemInteractionUpdate {
        if (!decision.allowed) return interrupt()
        if (!input.actionable) {
            if (input.motion != MotionPose.NEUTRAL || !input.pose.tracked) return interrupt()
            return update(frame, input.pose.copy(pointing = false, pinchEligible = false), aim,
                MotionPose.NEUTRAL, null, at, now, transportBusy)
        }
        val lock = decision.lock
        if (lock != null) {
            if (!enabled || frame != alignment || at < enabledAt || now-at !in 0..200 ||
                lastFrameAt?.let { at <= it || at-it > config.maxFrameAgeMs } == true ||
                input.motion != MotionPose.NONE || !input.pose.pointing ||
                (input.pose.pinchRatio ?: 0f) < config.pinchRelease || !lock.finite() ||
                lock != lock.clamped() || transportBusy || pending != null) return interrupt()
            lastFrameAt = at
            cursor.suspendInteraction()
            motion.reset()
            aim = lock
            val request = decision.action?.let { reserve(it,lock,now) }
            latest = SystemInteractionUpdate(decision.visual(CursorResult()), request = request)
            return latest
        }
        val pose = if (decision.pinch) input.pose else input.pose.copy(pinchEligible = false)
        val result = update(frame, pose, input.point, input.motion, palm, at, now, transportBusy)
        if (!decision.pinch && input.motion == MotionPose.NONE && input.pose.pointing &&
            result.cursor.state == CursorState.IDLE && !transportBusy) {
            aim = input.point ?: aim
            latest = result.copy(cursor = CursorResult(CursorState.POINTING, aim))
            return latest
        }
        return result
    }

    /** Cancel all interaction immediately while the presentation layer holds the last aim. */
    fun interrupt(): SystemInteractionUpdate {
        invalidate(lost = true)
        return latest
    }

    fun expire(nowMs: Long): SystemInteractionUpdate {
        if (lastFrameAt?.let { nowMs - it > config.maxFrameAgeMs } == true) invalidate(lost = true)
        return latest.copy(request = null)
    }

    fun update(
        frame: FrameAlignment, pose: CursorPose, mapped: CursorPoint?, motionPose: MotionPose,
        motionPoint: CursorPoint?, frameAtMs: Long, nowMs: Long, transportBusy: Boolean,
    ): SystemInteractionUpdate {
        if (!enabled) return SystemInteractionUpdate()
        if (alignment != frame) {
            disable()
            return latest
        }
        val previousAt = lastFrameAt
        if (frameAtMs < enabledAt || nowMs < frameAtMs || nowMs - frameAtMs > config.maxFrameAgeMs ||
            previousAt?.let { frameAtMs <= it } == true) {
            invalidate(lost = true)
            return latest
        }
        lastFrameAt = frameAtMs
        val gap = previousAt?.let { frameAtMs - it > config.maxFrameAgeMs } == true
        val jumped = previousWrist?.let { old -> pose.wrist?.distance(old)?.let { it > pose.palmWidth * 1.5f } } == true
        if (!pose.tracked || pose.pinchRatio?.isFinite() != true || mapped?.finite() != true || gap || jumped) {
            invalidate(lost = true)
            return latest
        }
        previousWrist = pose.wrist
        if (transportBusy && pending == null) {
            invalidate()
            latest = latest.copy(waitingForDispatch = true)
            return latest
        }
        if (motionPose == MotionPose.SCROLL || motionPose == MotionPose.NAVIGATION) {
            if (motionPoint?.finite() != true || motionPoint.x !in 0f..1f || motionPoint.y !in 0f..1f) {
                invalidate(lost = true)
                return latest
            }
            if (pending?.action == SystemAction.TAP || (pending != null && previousPose != motionPose)) {
                invalidate()
                latest = latest.copy(waitingForDispatch = transportBusy)
                return latest
            }
            cursor.suspendInteraction()
            previousPose = motionPose
            val movement = motion.update(motionPose, motionPoint, frameAtMs, !transportBusy && pending == null)
            val request = movement.action?.let { reserve(it, aim, nowMs) }
            latest = SystemInteractionUpdate(motion = movement, request = request)
            return latest
        }
        if (pending?.action?.isSwipe == true) {
            invalidate()
            latest = latest.copy(waitingForDispatch = transportBusy)
            return latest
        }
        previousPose = motionPose
        val movement = motion.update(motionPose, motionPoint ?: aim, frameAtMs, !transportBusy)
        val update = cursor.update(frame, pose, mapped, frameAtMs, nowMs)
        if (update.cursor.state == CursorState.TRACKING_LOST) {
            invalidate(lost = true)
            return latest
        }
        if (update.cursor.state == CursorState.POINTING) aim = update.cursor.position ?: aim
        val request = update.tap?.takeIf { pending == null && !transportBusy }?.let {
            tapId = it.id
            reserve(SystemAction.TAP, it.position, nowMs)
        }
        latest = SystemInteractionUpdate(update.cursor, movement, request)
        return latest
    }

    private fun reserve(action: SystemAction, position: CursorPoint, atMs: Long): SystemActionRequest {
        check(pending == null)
        lastAction = action
        outcome = ActionOutcome.DISPATCHING
        return SystemActionRequest(++sequence, action, position, atMs).also { pending = it }
    }

    fun complete(id: Long, result: ActionOutcome): Boolean {
        require(result in listOf(ActionOutcome.COMPLETED, ActionOutcome.CANCELLED, ActionOutcome.FAILED, ActionOutcome.UNAVAILABLE))
        if (!enabled || pending?.id != id) return false
        tapId?.let { cursor.complete(it, if (result == ActionOutcome.COMPLETED) TapOutcome.SUCCEEDED else TapOutcome.FAILED) }
        tapId = null
        pending = null
        outcome = result
        if (result != ActionOutcome.COMPLETED && result != ActionOutcome.UNAVAILABLE) disable()
        return true
    }
}
