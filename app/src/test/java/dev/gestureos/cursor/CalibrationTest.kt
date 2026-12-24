package dev.gestureos.cursor

import org.junit.Assert.*
import org.junit.Test

class CalibrationTest {
    private val original = CursorConfig(movement = Movement.RELATIVE, offsetX = 0.1f, verticalSensitivity = 3f)
    @Test fun roundTripAndRejectBrokenProfiles() {
        val data = ProfileCodec.encode(original)
        assertEquals(original, ProfileCodec.decode(data))
        assertNull(ProfileCodec.decode(data.replaceFirst("1.0", "NaN")))
        assertNull(ProfileCodec.decode(data + "|extra"))
    }

    @Test fun insufficientInterruptedAndStaleObservationsAreRejected() {
        val fit = HandCalibration(original)
        repeat(6) { fit.sample(it * 50L, fit.target) }
        fit.sample(310, null)
        assertFalse(fit.capture(320))
        repeat(8) { fit.sample(500 + it * 50L, fit.target) }
        assertFalse(fit.capture(1400))
        assertNull(fit.candidate)
    }

    @Test fun independentRangesAndValidationRetries() {
        val fit = HandCalibration(original)
        var now = 0L
        fun submit(x: Float, y: Float): Boolean {
            repeat(8) { now += 40; fit.sample(now, CursorPoint(0.4f + 0.2f*x, 0.3f + 0.4f*y)) }
            return fit.capture(now)
        }
        for ((i, target) in fit.targets.withIndex()) {
            if (i == 10) assertFalse(submit(0.9f, 0.2f))
            assertTrue(submit(target.x, target.y))
        }
        val c = fit.candidate!!
        assertEquals(1.5f, c.sensitivity, 0.001f)
        assertEquals(1f, c.verticalSensitivity, 0.001f)
        assertNull(fit.target)
        fit.retry(3)
        assertNull(fit.candidate)
        assertEquals(Movement.RELATIVE, original.movement)
    }

    @Test fun prePinchDoesNotPullACornerInward() {
        val click = CursorStateMachine()
        val pose = CursorPose(true, true, true, 0.8f)
        val corner = CursorPoint(1f, 0f)
        for (i in 0..6) click.update(pose, if (i == 6) corner else CursorPoint(0.98f, 0.02f), i*40L, i*40L)
        val contact = pose.copy(pinchRatio = 0.22f)
        click.update(contact, CursorPoint(0.9f, 0.1f), 280, 280)
        val hit = click.update(contact, CursorPoint(0.9f, 0.1f), 580, 580)
        assertTrue(hit.clicked)
        assertEquals(corner, hit.position)
    }
}
