package dev.gestureos.camera

/** No catch-up bursts. If processing is too slow the gesture freshness gate fails closed. */
class FaceSchedule {
    private var next = -1L
    private var cost = 0f
    private var activeAt = -1L
    fun cost(ms: Float) { cost = if (cost == 0f) ms else 0.8f * cost + 0.2f * ms }
    fun due(at: Long, preview: Boolean, hot: Boolean, hand: Boolean): Boolean {
        if (hand || preview) activeAt = at
        // CameraX latest-frame backpressure and the selected profile already pace eye-only work.
        if (preview && !hot) return true
        if (at < next) return false
        val interval = when {
            !preview && (activeAt < 0 || at - activeAt > 900) -> 220
            hot -> 110
            cost > 52f -> 100
            cost > 34f -> 80
            else -> 55
        }
        next = if (next < 0 || at - next > interval) at + interval else next + interval
        return true
    }
}
