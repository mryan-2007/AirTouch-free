package dev.gestureos.ui

import android.os.SystemClock
import android.view.View
import dev.gestureos.cursor.CursorPoint
import dev.gestureos.service.SessionStats

/** Display-only, bounded interpolation. Stop at the latest aim and never extrapolate a tap. */
class PointerDraw(private val view: View) {
    private var from: CursorPoint? = null
    private var drawn: CursorPoint? = null
    private var target: CursorPoint? = null
    private var start = 0L
    private var duration = 0L
    private var measurement: Long? = null

    fun submit(point: CursorPoint?, observed: Long?, pointing: Boolean) {
        val now = SystemClock.uptimeMillis()
        from = drawn
        target = point
        duration = if (pointing && point != drawn && drawn != null) ((now - start) / 2).coerceIn(0, 28) else 0
        if (point == null) drawn = null
        start = now
        measurement = observed
        view.postInvalidateOnAnimation()
    }

    fun next(): CursorPoint? {
        val point = target ?: return null
        val prev = from
        val elapsed = SystemClock.uptimeMillis() - start
        val result = if (prev != null && elapsed < duration) {
            val fraction = 0.55f + 0.45f * elapsed / duration
            view.postInvalidateOnAnimation()
            CursorPoint(prev.x + (point.x - prev.x) * fraction, prev.y + (point.y - prev.y) * fraction)
        } else point
        drawn = result
        SessionStats.draw(measurement)
        measurement = null
        return result
    }
}
