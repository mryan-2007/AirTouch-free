package dev.gestureos.cursor

import kotlin.math.PI
import kotlin.math.abs

/** Coordinates are normalized. Cutoffs are in Hz and velocity is in frame widths per second. */
class OneEuroFilter(private val config: CursorConfig) {
    private inner class Axis {
        private var raw = 0f
        private var velocity = 0f
        private var filtered = 0f
        private var output = 0f

        private fun alpha(dt: Float, hz: Float) = 1f / (1f + 1f / (2f * PI.toFloat() * hz * dt))

        fun step(value: Float, dt: Float, boundary: Float?): Float {
            // Discard outward filter travel at a stop, including the first inward sample.
            val pinned = boundary == 0f || boundary == 1f
            val reversing = (value - raw) * velocity < 0f && abs(value - raw) > maxOf(0.008f, config.deadZone * 2)

            if (dt <= 0f || pinned || (reversing && (value - raw) * (value - output) < 0f)) {
                raw = value
                filtered = value
                output = value
                velocity = 0f
            } else {
                val slope = (value - raw) / dt
                raw = value
                velocity += alpha(dt, config.derivativeCutoff) * (slope - velocity)
                val cutoff = config.minCutoff + config.beta * abs(velocity)
                filtered += alpha(dt, cutoff) * (value - filtered)
                // Gate the displayed value only. Sub-pixel movement accumulates in the filter.
                if (abs(filtered - output) > config.deadZone / (1f + 16f * abs(velocity))) output = filtered
            }
            return output
        }
    }

    private val x = Axis()
    private val y = Axis()
    private var last = -1L
    private var output = CursorPoint(0f, 0f)
    fun reset() { last = -1L }

    fun update(input: CursorPoint, ms: Long, boundary: CursorPoint? = null): CursorPoint {
        require(input.finite() && ms >= 0)
        if (ms <= last) return output
        val dt = if (last < 0 || ms - last > config.persistenceMs) 0f else (ms - last) / 1000f
        last = ms
        output = CursorPoint(x.step(input.x, dt, boundary?.x), y.step(input.y, dt, boundary?.y))
        return output
    }
}

/** Integrate only observed displacements. Clutching discards the baseline, never the pointer. */
class RelativeMouse(private val config: CursorConfig) {
    private var anchor: CursorPoint? = null
    private var last = 0L
    var position = CursorPoint(0.5f, 0.5f)
        private set

    fun clutch() { anchor = null }
    fun reset() { clutch(); position = CursorPoint(0.5f + config.offsetX, 0.5f + config.offsetY) }
    fun snap(point: CursorPoint) { clutch(); position = point.clamped() }
    init { reset() }

    fun update(point: CursorPoint, ms: Long): CursorPoint {
        val previous = anchor
        if (!point.finite() || (previous != null && ms <= last)) return position
        if (previous != null && ms - last <= config.maxFrameAgeMs) {
            val speed = point.distance(previous) * 1000f / (ms - last)
            val fine = config.precisionGain + (1f - config.precisionGain) * speed / (0.15f + speed)
            val gain = (fine + config.acceleration * speed / (0.75f + speed)) / (1f - 2f * config.edgeInset)
            position = CursorPoint(
                position.x + (point.x - previous.x) * config.sensitivity * gain / config.region.width,
                position.y + (point.y - previous.y) * config.verticalSensitivity * gain / config.region.height,
            ).clamped()
        }
        anchor = point
        last = ms
        return position
    }
}
