package dev.gestureos.face

import dev.gestureos.cursor.*
import dev.gestureos.interaction.SystemAction
import dev.gestureos.motion.MotionPose

data class VisionPlan(val mode: InputMode = InputMode.HAND, val eyes: EyeProfile? = null,
                      val shortcuts: Shortcuts = Shortcuts())

data class Decision(val allowed: Boolean = true, val pinch: Boolean = true,
                    val lock: CursorPoint? = null, val action: SystemAction? = null,
                    val paused: Boolean = false) {
    fun visual(cursor: CursorResult) = when {
        paused -> CursorResult()
        lock != null -> CursorResult(if (action == null) CursorState.PINCHING else CursorState.CLICKED,
            lock, clicked = action != null)
        else -> cursor
    }
}

/** Select a single owner before either gesture can dispatch. Used by practice and system controllers. */
class HybridControl(private val config: CursorConfig, private val plan: VisionPlan) {
    private val wink = plan.eyes?.let { WinkEngine(it, plan.shortcuts) }
    private val history = ArrayDeque<Pair<Long,CursorPoint>>()
    private var lastFace = -1L
    private var recent: Face? = null
    private var result = WinkResult()
    private var blockedUntil = -1L
    private var conflict = false

    fun interrupt() {
        result = wink?.cancel() ?: WinkResult()
        history.clear()
        lastFace = -1
        recent = null
    }

    fun update(input: PointerSample, sample: FaceSample?, at: Long, now: Long): Decision {
        val mode = plan.mode
        if (mode == InputMode.HAND) return Decision()
        // Neutral can clear a motion latch even while no gesture is allowed to dispatch.
        if (mode.usesWink && input.motion == MotionPose.NEUTRAL && input.pose.tracked) {
            interrupt()
            return Decision(allowed = wink?.paused != true, pinch = false, paused = wink?.paused == true)
        }
        val point = input.point
        val reject = Decision(false,false,paused = wink?.paused == true)
        if (!mode.usesWink || wink == null || point == null || !input.actionable ||
            result.locked?.let { point.distance(it) > 0.20f } == true ||
            now-at !in 0..200 || (sample != null && (sample.at != at || sample.count != 1 || sample.face?.safe != true))) {
            interrupt()
            return reject
        }
        if (sample != null) {
            val face = checkNotNull(sample.face)
            val invalid = lastFace >= 0 && (at-lastFace !in 1..190 || recent?.let { !face.continuous(it) } == true)
            lastFace = at
            recent = face
            if (invalid) { interrupt(); return reject }
        }
        if (lastFace < 0 || at-lastFace !in 0..175 || now-lastFace > 245) {
            interrupt()
            return reject
        }
        val face = recent ?: return reject
        val released = input.pose.pointing && (input.pose.pinchRatio ?: 0f) >= config.pinchRelease
        val eyesOpen = plan.eyes!!.right.open(face.right) && plan.eyes.left.open(face.left)
        if (conflict) {
            if (released && eyesOpen) conflict = false
            return reject
        }
        if (!released || input.motion != MotionPose.NONE) {
            val busy = result.locked != null || !eyesOpen || wink.paused || at < blockedUntil
            result = wink.cancel()
            history.clear()
            if (busy) {
                conflict = !wink.paused
                return reject
            }
            if (input.motion != MotionPose.NONE) return Decision(pinch = false)
            return Decision(pinch = mode.usesPinch)
        }
        while (history.isNotEmpty() && at - history.first().first > 245) history.removeFirst()
        val priorAim = history.lastOrNull()?.second
        val steady = priorAim != null && at - history.last().first <= 150 && history.size >= 2 && history.all { it.second.distance(priorAim) < 0.055f }
        if (sample != null) {
            val validAim = when {
                result.locked != null -> result.locked
                steady -> priorAim
                else -> null
            }
            result = wink.update(sample, validAim, now)
        } else result = result.copy(action = null)
        if (result.locked == null) history.addLast(at to point)
        if (result.action != null) blockedUntil = at + plan.shortcuts.cooldownMs
        if (result.paused) return Decision(false,false,paused = true)
        return Decision(pinch = mode.usesPinch && result.locked == null && eyesOpen && at >= blockedUntil,
            lock = result.locked, action = result.action)
    }
}
