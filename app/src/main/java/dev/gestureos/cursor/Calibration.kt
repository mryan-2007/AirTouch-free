package dev.gestureos.cursor

import kotlin.math.abs

/** Only scalar settings leave the application. Reject bad ranges through CursorConfig. */
object ProfileCodec {
    fun encode(c: CursorConfig) = with(c) {
        listOf("AirTouch-1", sensitivity, verticalSensitivity, offsetX, offsetY, acceleration, precisionGain,
            edgeInset, aimHistoryMs, minCutoff, beta, derivativeCutoff, deadZone,
            region.left, region.top, region.right, region.bottom, movement.name, pointing.name, partialTracking,
            graceMs, persistenceMs, pinchEntry, pinchRelease, pointArmMs, pinchDebounceMs, pinchConfirmMs,
            releaseMs, clickCooldownMs, approachTimeoutMs, smoothingMs, maxSpeed, maxFrameAgeMs).joinToString("|")
    }

    fun decode(data: String): CursorConfig? = runCatching {
        require(data.length <= 2048)
        val a = data.trim().split('|')
        require(a.size == 33 && a[0] == "AirTouch-1")
        fun f(i: Int) = a[i].toFloat()
        fun ms(i: Int) = a[i].toLong()
        CursorConfig(sensitivity = f(1), verticalSensitivity = f(2), offsetX = f(3), offsetY = f(4),
            acceleration = f(5), precisionGain = f(6), edgeInset = f(7), aimHistoryMs = ms(8),
            minCutoff = f(9), beta = f(10), derivativeCutoff = f(11), deadZone = f(12),
            region = CursorRect(f(13), f(14), f(15), f(16)), movement = Movement.valueOf(a[17]),
            pointing = Pointing.valueOf(a[18]), partialTracking = a[19].toBooleanStrict(),
            graceMs = ms(20), persistenceMs = ms(21), pinchEntry = f(22), pinchRelease = f(23),
            pointArmMs = ms(24), pinchDebounceMs = ms(25), pinchConfirmMs = ms(26),
            releaseMs = ms(27), clickCooldownMs = ms(28), approachTimeoutMs = ms(29),
            smoothingMs = f(30), maxSpeed = f(31), maxFrameAgeMs = ms(32))
    }.getOrNull()
}

fun regionAt(x: Float, y: Float, width: Float, height: Float): CursorRect {
    val w = width.coerceIn(0.30f, 1f)
    val h = height.coerceIn(0.30f, 1f)
    val left = (x - w / 2).coerceIn(0f, 1f - w)
    val top = (y - h / 2).coerceIn(0f, 1f - h)
    return CursorRect(left, top, left + w, top + h)
}

/** Uses only the current target's short stable window. Held-out targets never enter the fit. */
class HandCalibration(private val original: CursorConfig) {
    val targets = listOf(CursorPoint(0.5f, 0.5f), CursorPoint(0f, 0.5f), CursorPoint(1f, 0.5f),
        CursorPoint(0.5f, 0f), CursorPoint(0.5f, 1f), CursorPoint(0f, 0f), CursorPoint(1f, 0f),
        CursorPoint(1f, 1f), CursorPoint(0f, 1f), CursorPoint(0.5f, 0.5f),
        CursorPoint(0.25f, 0.70f), CursorPoint(0.73f, 0.28f))
    private val points = mutableListOf<CursorPoint>()
    private val window = ArrayDeque<Pair<Long, CursorPoint>>()
    val index get() = points.size
    val target get() = targets.getOrNull(index)
    val ready get() = window.size >= 7 && window.last().first - window.first().first >= 250
    val progress get() = window.size
    var error: Float? = null
        private set
    var candidate: CursorConfig? = null
        private set

    fun sample(at: Long, point: CursorPoint?) {
        if (point == null || !point.finite() || point != point.clamped()) {
            window.clear()
            return
        }
        if (window.isNotEmpty() && (at - window.last().first !in 1..200 ||
                window.any { it.second.distance(point) > 0.035f })) window.clear()
        window.addLast(at to point)
        while (window.size > 25) window.removeFirst()
    }

    fun retry(step: Int) {
        require(step in 0..index)
        while (points.size > step) points.removeAt(points.lastIndex)
        window.clear()
        error = null
        if (step < 5) candidate = null
    }

    fun capture(now: Long): Boolean {
        val expected = target ?: return false
        if (!ready || now - window.last().first !in 0..200) return false
        fun median(f: (CursorPoint) -> Float) = window.map { f(it.second) }.sorted()[window.size / 2]
        val point = CursorPoint(median { it.x }, median { it.y })
        window.clear()
        if (index in 1..4) {
            val center = points.first()
            val travel = when (index) {
                1 -> center.x - point.x
                2 -> point.x - center.x
                3 -> center.y - point.y
                else -> point.y - center.y
            }
            if (travel < 0.045f) return false
        }
        if (index == 4) {
            val w = points[2].x - points[1].x
            val h = point.y - points[3].y
            val region = regionAt(points[1].x + w / 2, points[3].y + h / 2, w, h)
            if (abs(region.left + region.width / 2 - points[1].x - w / 2) > 0.01f ||
                abs(region.top + region.height / 2 - points[3].y - h / 2) > 0.01f) return false
            candidate = original.copy(region = region, movement = Movement.ABSOLUTE,
                sensitivity = region.width / w, verticalSensitivity = region.height / h,
                offsetX = (0.5f - (points[0].x - points[1].x) / w).coerceIn(-0.3f, 0.3f),
                offsetY = (0.5f - (points[0].y - points[3].y) / h).coerceIn(-0.3f, 0.3f),
                edgeInset = 0f, precisionGain = 1f)
        } else if (index >= 5) {
            val mapped = CursorMapper(checkNotNull(candidate)).map(point,
                CursorTransform(1f, 0f, 0f, 0f, 1f, 0f), CursorRect(0f, 0f, 1f, 1f)) ?: return false
            val miss = mapped.distance(expected)
            error = miss
            if (miss > if (index < 9) 0.16f else 0.095f) return false
        }
        points.add(point)
        return true
    }
}
