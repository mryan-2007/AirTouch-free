package dev.gestureos.cursor

import org.junit.Assert.*
import org.junit.Test

class PrecisionTest {
    private val unit = CursorRect(0f, 0f, 1f, 1f)
    private val identity = CursorTransform(1f, 0f, 0f, 0f, 1f, 0f)
    private val config = CursorConfig(region = CursorRect(0.2f, 0.2f, 0.8f, 0.8f))
    private fun map(c: CursorConfig, x: Float, y: Float) =
        CursorMapper(c).map(CursorPoint(x, y), identity, unit)!!

    @Test fun independentGainsAndOffsets() {
        val a = map(config.copy(sensitivity = 2f), 0.575f, 0.575f)
        assertEquals(0.75f, a.x, 0.001f)
        assertEquals(0.625f, a.y, 0.001f)
        val b = map(config.copy(offsetX = 0.1f, offsetY = -0.1f), 0.44f, 0.56f)
        assertTrue(b.distance(CursorPoint(0.5f, 0.5f)) < 0.0001f)
    }

    @Test fun cornersAndMonotonicTravelWithOffsets() {
        val c = config.copy(offsetX = 0.25f, offsetY = -0.3f, precisionGain = 0.5f, edgeInset = 0.07f)
        for (x in listOf(0f, 1f)) for (y in listOf(0f, 1f)) {
            assertEquals(CursorPoint(x, y), map(c, 0.2f + 0.6f * x, 0.2f + 0.6f * y))
        }
        val path = (0..500).map { map(c, it / 500f, it / 500f) }
        assertTrue(path.zipWithNext().all { (a,b) -> a.x <= b.x && a.y <= b.y && a.distance(b) < 0.04f })
    }

    @Test fun compareReentryFromBeyondTheRegionAt30Hz() {
        // Before the first reversal both filters are stationary, so the legacy path
        // uses the unchanged One Euro recurrence without the new boundary argument.
        val before = OneEuroFilter(config)
        val after = OneEuroFilter(config)
        var previous: CursorPoint? = null
        var oldFrame = -1
        var newFrame = -1
        for (i in 0..39) {
            val t = i * 1000L / 30
            val raw = CursorPoint(if (i < 20) 0.90f else 0.79f, 0.5f)
            val old = map(config,before.update(raw,t).x,raw.y)
            val mapped = map(config,raw.x,raw.y)
            val current = after.update(mapped,t,previous)
            previous = current
            if (i >= 20 && old.x < 1 && oldFrame < 0) oldFrame = i-20
            if (i >= 20 && current.x < 1 && newFrame < 0) newFrame = i-20
        }
        println("Re-entry intervals at 30 Hz, before/after: $oldFrame / $newFrame")
        assertEquals(0,newFrame)
        assertTrue(oldFrame > newFrame)
    }

    @Test fun discardEdgeDebtAndReverseAtFirstInwardSample() {
        val mouse = RelativeMouse(config.copy(sensitivity = 3f))
        val filter = OneEuroFilter(config)
        fun move(x: Float, t: Long) = mouse.update(filter.update(CursorPoint(x, 0.5f), t, mouse.position), t)
        move(0.4f, 0)
        for (i in 1..6) move(0.4f + i * 0.08f, i * 40L)
        assertEquals(1f, mouse.position.x)
        assertTrue(move(0.87f, 280).x < 1f)
    }
}
