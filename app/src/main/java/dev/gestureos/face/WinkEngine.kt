package dev.gestureos.face

import dev.gestureos.cursor.CursorPoint
import dev.gestureos.interaction.SystemAction

data class Shortcuts(
    val doubleTap: Boolean = false, val longPress: Boolean = false, val back: Boolean = false,
    val home: Boolean = false, val pause: Boolean = false, val resume: Boolean = false,
    val minimumMs: Long = 0, val holdMs: Long = 800, val doubleMs: Long = 550, val cooldownMs: Long = 400,
) {
    init {
        require(minimumMs == 0L || minimumMs in 180..350)
        require(holdMs in 700..1200 && doubleMs in 450..700 && cooldownMs in 300..800)
    }
}

data class WinkResult(val locked: CursorPoint? = null, val action: SystemAction? = null,
                      val paused: Boolean = false, val reliable: Boolean = false)

/** Only a fresh, observed reopening can complete a wink. No callbacks, timers or blink predictions. */
class WinkEngine(private val profile: EyeProfile, private val options: Shortcuts) {
    private enum class Side { RIGHT, LEFT }
    private var side: Side? = null
    private var closedAt = -1L
    private var lastClosed = -1L
    private var lastAt = -1L
    private var openAt = -1L
    private var bilateralAt = -1L
    private var raiseAt = -1L
    private var waitUntil = -1L
    private var firstRelease = -1L
    private var lock: CursorPoint? = null
    private var prior: Face? = null
    private var samples = 0
    var paused = false
        private set

    fun cancel(): WinkResult {
        lock = null
        side = null
        firstRelease = -1
        closedAt = -1
        lastClosed = -1
        samples = 0
        openAt = -1
        bilateralAt = -1
        raiseAt = -1
        prior = null
        return WinkResult(paused = paused)
    }

    private fun finish(action: SystemAction?, t: Long): WinkResult {
        val aim = lock
        cancel()
        waitUntil = t + options.cooldownMs
        return WinkResult(aim, action, paused, true)
    }

    fun update(sample: FaceSample, aim: CursorPoint?, now: Long): WinkResult {
        val t = sample.at
        val f = sample.face
        if (t < 0 || t <= lastAt || now - t !in 0..200 || aim == null || !aim.finite() ||
            aim != aim.clamped() || f == null || sample.count != 1 || !f.safe) return cancel()
        val gap = lastAt >= 0 && t-lastAt > 190
        lastAt = t
        if (gap || prior?.let { !f.continuous(it) } == true) return cancel()
        prior = f
        val ro = profile.right.open(f.right)
        val lo = profile.left.open(f.left)
        val rc = profile.right.evidence(f.right) >= 0.68f
        val lc = profile.left.evidence(f.left) >= 0.68f
        if (paused) {
            if (options.resume && ro && lo && f.brow > maxOf(0.65f,profile.brow + 0.32f)) {
                if (raiseAt < 0) raiseAt = t
                if (t - raiseAt >= 500) { paused = false; return finish(null,t) }
            } else raiseAt = -1
            return WinkResult(paused = true)
        }
        if (rc && lc) {
            val start = bilateralAt.takeIf { it >= 0 } ?: t
            cancel()
            prior = f
            bilateralAt = start
            if (options.pause && t-start >= 2000) paused = true
            return WinkResult(paused = paused)
        }
        if (bilateralAt >= 0) return cancel()
        if (t < waitUntil) return WinkResult(reliable = true)
        if (ro && lo) {
            if (side != null) {
                val elapsed = t - closedAt
                val min = options.minimumMs.takeIf { it > 0 } ?: profile.minimumMs
                if (elapsed < min || elapsed > 3500 || samples < 3 || t-lastClosed > 165) return cancel()
                if (elapsed >= options.holdMs) {
                    val action = when {
                        side == Side.RIGHT && options.longPress -> SystemAction.LONG_PRESS
                        side == Side.LEFT && options.home -> SystemAction.HOME
                        else -> null
                    }
                    return finish(action,t)
                }
                if (side == Side.LEFT) return finish(if (options.back) SystemAction.BACK else null,t)
                if (!options.doubleTap) return finish(SystemAction.TAP,t)
                if (firstRelease >= 0) return finish(SystemAction.DOUBLE_TAP,t)
                firstRelease = t
                side = null
                samples = 0
                openAt = t
            }
            if (firstRelease >= 0 && t-firstRelease >= options.doubleMs) return finish(SystemAction.TAP,t)
            if (openAt < 0) openAt = t
            return WinkResult(lock, reliable = true)
        }
        // A partially closing fellow eye vetoes even an asynchronous bilateral blink.
        val seen = when {
            rc && lo -> Side.RIGHT
            lc && ro -> Side.LEFT
            else -> null
        }
        if (seen == null) {
            if (side == Side.RIGHT && !lo || side == Side.LEFT && !ro || !lo && !ro) return cancel()
            if (side != null && t-lastClosed > 130) return cancel()
            if (side == null && firstRelease >= 0) return cancel()
            return WinkResult(lock)
        }
        if (side == null) {
            val second = firstRelease >= 0
            if (openAt < 0 || t-openAt < (if (second) 90 else 180)) return cancel()
            if (second && (seen != Side.RIGHT || t-firstRelease > options.doubleMs)) return cancel()
            if (seen == Side.LEFT && !options.back && !options.home) return cancel()
            side = seen
            if (!second) lock = aim
            closedAt = t
        }
        if (seen != side || t-closedAt > 3500) return cancel()
        lastClosed = t
        samples++
        return WinkResult(lock, reliable = true)
    }
}
