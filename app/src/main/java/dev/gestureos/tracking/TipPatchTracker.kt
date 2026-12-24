package dev.gestureos.tracking

import dev.gestureos.cursor.CursorPoint
import dev.gestureos.cursor.CursorPoseDetector
import dev.gestureos.recognition.isotropicLandmarks
import dev.gestureos.recognition.Point3
import java.nio.ByteBuffer
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Short-baseline block matching on two local green-channel patches. Match against
 * the last real hand only, never against earlier estimates. Worker-confined.
 */
class TipPatchTracker {
    private class Patch {
        private val seed = IntArray(SIZE * SIZE)
        private val current = IntArray(SIZE * SIZE)
        private var x = 0
        private var y = 0

        private fun read(rgba: ByteBuffer, width: Int, target: IntArray) {
            var i = 0
            for (row in y - BORDER..y + BORDER) {
                var offset = (row * width + x - BORDER) * 4 + 1
                repeat(SIZE) {
                    target[i++] = rgba.get(offset).toInt() and 255
                    offset += 4
                }
            }
        }

        fun start(rgba: ByteBuffer, width: Int, height: Int, point: Point3): Boolean {
            if (!point.isFinite()) return false
            x = (point.x * width).roundToInt()
            y = (point.y * height).roundToInt()
            if (x !in BORDER until width - BORDER || y !in BORDER until height - BORDER) return false
            read(rgba, width, seed)
            var xx = 0.0
            var yy = 0.0
            var xy = 0.0
            for (row in -R..R) for (col in -R..R) {
                val i = CENTER + row * SIZE + col
                val gx = seed[i + 1] - seed[i - 1]
                val gy = seed[i + SIZE] - seed[i - SIZE]
                xx += gx * gx
                yy += gy * gy
                xy += gx * gy
            }
            // Reject flat regions and single edges (aperture ambiguity).
            return xx * yy - xy * xy > 3500.0 * (xx + yy)
        }

        private fun match(a: IntArray, b: IntArray, from: Int): Int? {
            var best = Int.MAX_VALUE
            var second = Int.MAX_VALUE
            var index = CENTER
            for (dy in -SEARCH..SEARCH) for (dx in -SEARCH..SEARCH) {
                val to = CENTER + dy * SIZE + dx
                var cost = 0
                for (row in -R..R) {
                    for (k in row * SIZE - R..row * SIZE + R) cost += abs(a[from + k] - b[to + k])
                    if (cost > second) break
                }
                if (cost < best) {
                    second = best
                    best = cost
                    index = to
                } else if (cost < second) second = cost
            }
            return index.takeIf { best < 81 * 18 && best * 10 < second * 9 }
        }

        fun displacement(rgba: ByteBuffer, width: Int): CursorPoint? {
            read(rgba, width, current)
            val next = match(seed, current, CENTER) ?: return null
            val back = match(current, seed, next) ?: return null
            if (abs(back / SIZE - BORDER) > 1 || abs(back % SIZE - BORDER) > 1) return null
            return CursorPoint((next % SIZE - BORDER).toFloat(), (next / SIZE - BORDER).toFloat())
        }
    }

    private val detector = CursorPoseDetector()
    private val tip = Patch()
    private val joint = Patch()
    private var seedAt = -1L
    private var last = -1L
    private var width = 0
    private var height = 0
    private var anchor = CursorPoint(0f, 0f)
    private var delta = CursorPoint(0f, 0f)
    fun reset() { seedAt = -1; last = -1 }

    fun update(rgba: ByteBuffer, w: Int, h: Int, at: Long, landmarks: List<Point3>): CursorPoint? {
        if (at <= last || rgba.limit() < w * h * 4) return null
        last = at
        if (landmarks.isNotEmpty()) {
            seedAt = -1
            if (landmarks.size == 21 && (5..8).all { landmarks[it].x in 0f..1f && landmarks[it].y in 0f..1f } &&
                detector.reliableIndex(isotropicLandmarks(landmarks, w, h)) &&
                landmarks[7].distance(landmarks[8]) > 0.018f &&
                tip.start(rgba, w, h, landmarks[8]) && joint.start(rgba, w, h, landmarks[7])) {
                seedAt = at
                width = w
                height = h
                anchor = CursorPoint(landmarks[8].x, landmarks[8].y)
                delta = CursorPoint(0f, 0f)
            }
            return null
        }
        if (seedAt < 0 || at - seedAt > 150 || w != width || h != height) return null
        val a = tip.displacement(rgba, w)
        val b = joint.displacement(rgba, w)
        if (a == null || b == null || a.distance(b) > 2.5f || a.distance(delta) > 12f ||
            (a.x == 0f && a.y == 0f) || (b.x == 0f && b.y == 0f)) {
            seedAt = -1
            return null
        }
        delta = a
        return CursorPoint(anchor.x + a.x / w, anchor.y + a.y / h)
    }

    private companion object {
        const val R = 4
        const val SEARCH = 12
        const val BORDER = SEARCH + R
        const val SIZE = 2 * BORDER + 1
        const val CENTER = BORDER * SIZE + BORDER
    }
}
