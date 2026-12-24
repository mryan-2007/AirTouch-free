package dev.gestureos.cursor

import dev.gestureos.motion.MotionPose
import dev.gestureos.motion.MotionPoseDetector
import dev.gestureos.recognition.Point3
import dev.gestureos.recognition.RecognitionConfig
import dev.gestureos.recognition.isotropicLandmarks
import dev.gestureos.recognition.jointAngle

enum class Tracking { TRACKING, TEMPORARY_LOSS, RECOVERING, LOST, DISENGAGED }
enum class Source { HAND, INDEX, PATCH, HOLD, NONE }
enum class Reason { OK, NO_HAND, GEOMETRY, POSE, CLUTCH, DELAY, JUMP, INTERRUPTED, MOTION }

data class PointerSample(
    val state: Tracking = Tracking.DISENGAGED,
    val point: CursorPoint? = null,
    val source: Source = Source.NONE,
    val reason: Reason = Reason.CLUTCH,
    val pose: CursorPose = CursorPose(),
    val motion: MotionPose = MotionPose.NONE,
) {
    val actionable get() = state == Tracking.TRACKING && source == Source.HAND && pose.tracked
    fun visual(click: CursorResult): CursorResult = when {
        !actionable -> CursorResult(if (state == Tracking.DISENGAGED) CursorState.IDLE else CursorState.TRACKING_LOST, point)
        reason == Reason.MOTION -> click
        else -> click.copy(position = click.position ?: point)
    }
}

/** Shared by preview and accessibility. Only complete, fresh hand observations reach actions. */
class PointerTracker(private val config: CursorConfig, recognition: RecognitionConfig = RecognitionConfig()) {
    // Custom caps down to 5 Hz can deliberately leave more than 150 ms between observations.
    // An explicit miss still suspends actions immediately, at every cap.
    private val silenceMs = maxOf(config.graceMs, 1000L / recognition.maxFps + 35L)
        .coerceAtMost(config.persistenceMs)
    private val detector = CursorPoseDetector(recognition)
    private val motion = MotionPoseDetector(recognition, config.pinchRelease)
    private val filter = OneEuroFilter(config)
    private val relative = RelativeMouse(config)
    private val mapper = CursorMapper(config)
    private val unit = CursorRect(0f, 0f, 1f, 1f)
    private val identity = CursorTransform(1f, 0f, 0f, 0f, 1f, 0f)
    private var lastFrame = -1L
    private var deliveredAt = -1L
    private var goodAt = -1L
    private var lastTip: CursorPoint? = null
    private var wrist: Point3? = null
    private var side: String? = null
    private var recoveryAt = -1L
    private var position: CursorPoint? = null
    private var engaged = false
    var sample = PointerSample()
        private set

    fun reset() {
        lastFrame = -1
        relative.reset()
        disengage()
    }

    private fun disengage(lost: Boolean = false, reason: Reason = Reason.CLUTCH): PointerSample {
        filter.reset()
        relative.clutch()
        engaged = false
        lastTip = null
        wrist = null
        side = null
        position = null
        goodAt = -1
        recoveryAt = -1
        sample = PointerSample(if (lost) Tracking.LOST else Tracking.DISENGAGED, reason = reason)
        return sample
    }

    private fun hold(now: Long, reason: Reason, patch: CursorPoint? = null, at: Long = now): PointerSample {
        recoveryAt = -1
        if (goodAt < 0 || now - goodAt > config.persistenceMs) return disengage(true, reason)
        val canBridge = sample.source == Source.PATCH || sample.source == Source.INDEX ||
            (sample.actionable && sample.pose.pointing && (sample.pose.pinchRatio ?: 0f) >= config.pinchRelease)
        val flow = canBridge && config.partialTracking && engaged && patch != null && patch.finite() &&
            patch.x in 0f..1f && patch.y in 0f..1f && now - goodAt <= config.graceMs &&
            lastTip?.distance(patch)?.let { it <= 0.10f } == true
        if (flow) move(checkNotNull(patch), at)
        sample = PointerSample(Tracking.TEMPORARY_LOSS, position, if (flow) Source.PATCH else Source.HOLD, reason)
        return sample
    }

    /** Discard hand travel during a locked wink. Absolute mode catches up in bounded steps. */
    fun resumeFrom(held: CursorPoint) {
        position = held
        relative.snap(held)
        filter.reset()
        recoveryAt = -1
        sample = sample.copy(state = Tracking.RECOVERING, point = held)
    }

    fun expire(now: Long): PointerSample {
        if (goodAt >= 0 && now - goodAt > config.persistenceMs) return disengage(true, Reason.INTERRUPTED)
        if (deliveredAt >= 0 && now - deliveredAt > silenceMs && sample.state == Tracking.TRACKING) {
            return hold(now, Reason.DELAY)
        }
        return sample
    }

    private fun move(tip: CursorPoint, at: Long, recovering: Boolean = false) {
        // Use the same upright, front-mirrored image for both controllers, independent of letterboxing.
        val input = CursorPoint(1f - tip.x, tip.y)
        val target = if (config.movement == Movement.RELATIVE) {
            relative.update(filter.update(input, at, relative.position), at)
        } else {
            val mapped = checkNotNull(mapper.map(input, identity, unit))
            // Bound the filter input too. Excess travel must never have to be paid back.
            val previous = position
            val stops = CursorPoint(
                if (mapped.x == 0f || mapped.x == 1f) mapped.x else previous?.x ?: mapped.x,
                if (mapped.y == 0f || mapped.y == 1f) mapped.y else previous?.y ?: mapped.y)
            filter.update(mapped, at, stops)
        }
        val old = position
        position = if (old != null && recovering) {
            val fraction = (0.045f / old.distance(target).coerceAtLeast(0.045f))
            CursorPoint(old.x + (target.x - old.x) * fraction, old.y + (target.y - old.y) * fraction)
        } else target
        lastTip = tip
    }

    fun update(points: List<Point3>, width: Int, height: Int, at: Long, now: Long,
               patch: CursorPoint? = null, handSide: String? = null): PointerSample {
        if (at < 0 || at <= lastFrame || at > now || now - at > config.maxFrameAgeMs) return hold(now, Reason.DELAY)
        val gap = lastFrame >= 0 && at - lastFrame > silenceMs
        lastFrame = at
        deliveredAt = now
        if (goodAt >= 0 && now - goodAt > config.persistenceMs) disengage(true, Reason.INTERRUPTED)
        if (points.isEmpty()) return hold(now, Reason.NO_HAND, patch, at)
        fun visible(i: Int) = points[i].let { it.isFinite() && it.x in 0f..1f && it.y in 0f..1f }
        if (points.size != 21 || !(5..8).all(::visible)) return hold(now, Reason.GEOMETRY)
        val hand = isotropicLandmarks(points, width, height)
        val tip = CursorPoint(points[8].x, points[8].y)
        val complete = points.indices.all(::visible)
        val pose = if (complete) detector.detect(hand, config.pointing) else CursorPose()
        val kind = if (pose.tracked) motion.detect(hand) else MotionPose.NONE
        val changed = side != null && handSide != null && side != handSide
        val jumped = pose.tracked && wrist?.distance(hand[0])?.let { it > 1.5f * pose.palmWidth } == true
        if (changed || jumped) return disengage(true, Reason.JUMP)
        if (kind == MotionPose.NEUTRAL || (pose.tracked && !pose.pinchEligible &&
                jointAngle(hand[5], hand[6], hand[7]) < 100f)) {
            // A closed fist clutches the mouse and supplies neutral to the navigation latch.
            disengage()
            return sample.copy(motion = kind, pose = pose.copy(pointing = false, pinchEligible = false)).also { sample = it }
        }
        val moving = kind == MotionPose.SCROLL || kind == MotionPose.NAVIGATION
        val ratio = pose.pinchRatio ?: Float.POSITIVE_INFINITY
        // Preserve the armed aim while the index flexes on the way to contact.
        val approaching = !pose.pointing && ratio < 0.85f && hand[5].distance(hand[8]) < pose.palmWidth
        val contact = engaged && pose.pinchEligible && (ratio < config.pinchRelease + 0.08f || approaching)
        if (!moving && lastTip?.distance(tip)?.let { it > 0.22f } == true &&
            sample.state == Tracking.TRACKING) return hold(now, Reason.JUMP)
        val partial = !complete && detector.reliableIndex(hand) && engaged
        if (!pose.tracked && !partial) return hold(now, Reason.GEOMETRY)
        if (!moving && !partial && !contact && !pose.pointing) return hold(now, Reason.POSE)
        if (handSide != null) side = handSide
        if (pose.tracked) wrist = pose.wrist
        val recovering = gap || sample.state == Tracking.LOST || sample.state == Tracking.TEMPORARY_LOSS || sample.state == Tracking.RECOVERING ||
            (sample.source == Source.INDEX && !partial)
        if (recovering && (recoveryAt < 0 || gap || (sample.source == Source.INDEX && !partial))) {
            recoveryAt = at
            relative.clutch()
            filter.reset()
        }
        if (moving) {
            engaged = false
            relative.clutch()
            filter.reset()
            lastTip = null
        } else if (!contact || (pose.pointing && ratio >= config.pinchRelease)) {
            move(tip, at, recovering)
            if (pose.pointing) engaged = true
        } else {
            relative.clutch()
            filter.reset()
        }
        goodAt = now
        val settling = recovering && (at - recoveryAt < 80 || (!moving && !contact && config.movement == Movement.ABSOLUTE &&
            position?.distance(checkNotNull(mapper.map(CursorPoint(1f - tip.x, tip.y), identity, unit)))?.let { it > 0.08f } == true))
        if (!settling) recoveryAt = -1
        sample = PointerSample(
            if (settling) Tracking.RECOVERING else Tracking.TRACKING,
            if (moving) position ?: CursorPoint(0.5f, 0.5f) else position,
            if (partial) Source.INDEX else Source.HAND,
            when { moving -> Reason.MOTION; partial -> Reason.GEOMETRY; settling -> Reason.INTERRUPTED; else -> Reason.OK },
            if (settling || partial) CursorPose() else pose,
            if (settling) MotionPose.NONE else kind,
        )
        return sample
    }
}
