package dev.gestureos.tracking

import dev.gestureos.recognition.Point3
import java.nio.ByteBuffer
import org.junit.Assert.*
import org.junit.Test

class TipPatchTrackerTest {
    private val hand = List(21) { Point3(0.5f, when (it) { 5 -> 0.95f; 6 -> 0.76f; 7 -> 0.57f; else -> 0.3f }) }
    private fun image(dx: Int, joint: Int = dx): ByteBuffer {
        val pixels = ByteBuffer.allocate(40000)
        for (y in 0..99) for (x in 0..99) {
            val u = x - if (y < 50) dx else joint
            pixels.put((y * 100 + x) * 4 + 1, ((u * 31 + y * 79 + u * y * 17) xor (u * 503)).toByte())
        }
        return pixels
    }

    @Test fun twoTexturedPatchesAgreeAndCannotExtendTheDeadline() {
        val tracker = TipPatchTracker()
        tracker.update(image(0), 100, 100, 0, hand)
        assertEquals(0.55f, tracker.update(image(5), 100, 100, 50, emptyList())!!.x, 0.001f)
        assertEquals(0.57f, tracker.update(image(7), 100, 100, 100, emptyList())!!.x, 0.001f)
        assertNull(tracker.update(image(7), 100, 100, 151, emptyList()))
    }

    @Test fun invalidFingerCannotSeedAPatch() {
        val tracker = TipPatchTracker()
        tracker.update(image(0), 100, 100, 0, hand.toMutableList().apply { this[5] = this[6] })
        assertNull(tracker.update(image(4), 100, 100, 40, emptyList()))
    }

    @Test fun rejectFlatBackgroundAndInconsistentMotion() {
        val tracker = TipPatchTracker()
        tracker.update(ByteBuffer.allocate(40000), 100, 100, 0, hand)
        assertNull(tracker.update(image(3), 100, 100, 30, emptyList()))
        tracker.update(image(0), 100, 100, 60, hand)
        assertNull(tracker.update(image(5, -6), 100, 100, 90, emptyList()))
        assertNull(tracker.update(image(4), 100, 100, 120, emptyList()))
        tracker.update(image(0), 100, 100, 150, hand)
        assertNull(tracker.update(image(0), 100, 100, 180, emptyList()))
    }
}
