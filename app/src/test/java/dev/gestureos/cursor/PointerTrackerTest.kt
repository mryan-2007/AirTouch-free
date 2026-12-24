package dev.gestureos.cursor

import dev.gestureos.recognition.Gesture
import dev.gestureos.recognition.HandFixtures
import dev.gestureos.recognition.Point3
import dev.gestureos.motion.MotionPose
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt

class PointerTrackerTest {
    private val open = HandFixtures.hand(Gesture.OPEN_PALM)
    private val fist = HandFixtures.hand(Gesture.CLOSED_FIST)
    private val pointing = fist.mapIndexed { i, p -> if (i in 5..8) open[i] else p }
    private val cfg = CursorConfig(deadZone = 0.002f)
    private fun PointerTracker.frame(at: Long, hand: List<Point3> = pointing, patch: CursorPoint? = null) =
        update(hand, 480, 480, at, at, patch)

    @Test fun relaxedBothHandsAndBentIndexWithNaturalThumb() {
        val relaxed = pointing.toMutableList()
        (1..4).forEach { relaxed[it] = open[it] }
        relaxed[8] = relaxed[8].copy(x = 0.413f)
        for (hand in listOf(relaxed, relaxed.map { it.copy(x = 1f - it.x) },
            relaxed.map { Point3(it.y, 1f - it.x, it.z) })) {
            assertTrue(PointerTracker(cfg).frame(0, hand).actionable)
            assertFalse(PointerTracker(cfg.copy(pointing = Pointing.STRICT)).frame(0, hand).actionable)
        }
    }

    @Test fun temporaryLossFreezesThenHidesAndRecoveryNeedsNewFrames() {
        val tracker = PointerTracker(cfg)
        val start = tracker.frame(0)
        assertTrue(start.actionable)
        assertFalse(tracker.frame(100, emptyList()).actionable)
        assertEquals(start.point, tracker.frame(300, emptyList()).point)
        assertEquals(Tracking.RECOVERING, tracker.frame(340).state)
        assertFalse(tracker.frame(370).actionable)
        assertTrue(tracker.frame(440).actionable)
        assertEquals(Tracking.TEMPORARY_LOSS, tracker.expire(700).state)
        assertNull(tracker.expire(841).point)
        assertEquals(Tracking.LOST, tracker.sample.state)
    }

    @Test fun croppedPinkyCanMoveOnlyAnEngagedPointer() {
        val cropped = pointing.toMutableList().apply { this[20] = this[20].copy(x = 1.1f) }
        val tracker = PointerTracker(cfg)
        assertNull(tracker.frame(0, cropped).point)
        tracker.frame(60)
        val partial = tracker.frame(100, cropped)
        assertEquals(Source.INDEX, partial.source)
        assertNotNull(partial.point)
        assertFalse(partial.actionable)
        assertFalse(tracker.frame(130).actionable)
    }

    @Test fun fallbackNeverArmsAndExpiresBeforeFreeze() {
        for (enabled in listOf(true, false)) {
            val tracker = PointerTracker(cfg.copy(partialTracking = enabled))
            tracker.frame(0)
            val flow = tracker.frame(50, emptyList(), CursorPoint(0.37f, 0.2f))
            assertEquals(if (enabled) Source.PATCH else Source.HOLD, flow.source)
            assertFalse(flow.actionable)
            assertEquals(Source.HOLD, tracker.frame(90, emptyList(), CursorPoint(0.99f, 0.1f)).source)
            assertEquals(Source.HOLD, tracker.frame(180, emptyList(), CursorPoint(0.38f, 0.2f)).source)
            assertNull(tracker.frame(420, emptyList(), CursorPoint(0.38f, 0.2f)).point)
        }
    }

    @Test fun relativeClutchDiscardsTravelAndPreservesAim() {
        val tracker = PointerTracker(cfg.copy(movement = Movement.RELATIVE))
        tracker.frame(0)
        val shifted = pointing.map { it.copy(x = it.x - 0.05f) }
        val aim = tracker.frame(50, shifted).point!!
        assertTrue(aim.x > 0.5f)
        assertEquals(Tracking.DISENGAGED, tracker.frame(90, fist).state)
        assertEquals(aim, tracker.frame(140).point)
        val mouse = RelativeMouse(cfg)
        mouse.update(CursorPoint(0f, 0f), 0)
        assertEquals(CursorPoint(1f, 1f), mouse.update(CursorPoint(1f, 1f), 34))
    }

    @Test fun twoFingersCannotPointAndUnknownPoseDoesNotEraseAim() {
        val tracker = PointerTracker(cfg)
        val aim = tracker.frame(0).point
        assertEquals(aim, tracker.frame(40, open).point)
        assertFalse(tracker.sample.actionable)
        val scroll = pointing.mapIndexed { i, p -> if (i in 9..12) open[i] else p }
        val sample = PointerTracker(cfg).frame(0, scroll)
        assertFalse(sample.pose.pointing)
        assertEquals(MotionPose.SCROLL, sample.motion)
    }

    @Test fun deliberateLowRateIsDifferentFromAnExplicitMiss() {
        val tracker = PointerTracker(cfg, dev.gestureos.recognition.RecognitionConfig(maxFps = 5))
        tracker.frame(0)
        assertTrue(tracker.expire(180).actionable)
        assertTrue(tracker.frame(200).actionable)
        assertFalse(tracker.frame(400, emptyList()).actionable)
    }

    @Test fun stretchedThumbCannotFakeAPinch() {
        val tracker = PointerTracker(cfg)
        tracker.frame(0)
        val invalid = pointing.toMutableList()
        invalid[3] = Point3(0.96f, 0.91f)
        invalid[4] = invalid[8].copy(x = 0.36f)
        assertEquals(Reason.GEOMETRY, tracker.frame(40, invalid).reason)
        assertFalse(tracker.sample.actionable)
    }

    @Test fun outlierAndOldInputCannotTriggerAnAction() {
        val tracker = PointerTracker(cfg)
        val aim = tracker.frame(30).point
        val jump = pointing.mapIndexed { i,p -> if (i in 5..8) p.copy(x = p.x + 0.3f) else p }
        assertEquals(aim, tracker.frame(70, jump).point)
        assertFalse(tracker.sample.actionable)
        assertFalse(tracker.frame(30).actionable)
        assertFalse(tracker.update(pointing, 480, 480, 110, 600).actionable)
    }

    @Test fun prePinchHistoryLocksEarlierStableAimUntilRelease() {
        val click = CursorStateMachine()
        val pose = CursorPoseDetector().detect(pointing)
        val aim = CursorPoint(0.3f, 0.5f)
        for (ms in 0L..240 step 40) click.update(pose, aim, ms, ms)
        click.update(pose, aim.copy(x = 0.33f), 280, 280)
        val closed = pose.copy(pointing = false, pinchRatio = 0.15f)
        val results = (320L..960 step 40).map { click.update(closed, aim.copy(x = 0.4f), it, it) }
        assertEquals(aim, results.single { it.clicked }.position)
    }

    @Test fun lowGainPreservesEdgesAndHighGainMatchesThePreviewGuide() {
        val bounds = CursorRect(0f, 0f, 1f, 1f)
        val transform = CursorTransform(1f, 0f, 0f, 0f, 1f, 0f)
        for (c in listOf(cfg.copy(sensitivity = 0.5f, verticalSensitivity = 0.7f),
            cfg.copy(sensitivity = 2.4f, verticalSensitivity = 1.4f))) {
            val guide = c.activeRegion
            val mapper = CursorMapper(c)
            val start = mapper.map(CursorPoint(guide.left, guide.top), transform, bounds)!!
            val end = mapper.map(CursorPoint(guide.right, guide.bottom), transform, bounds)!!
            assertTrue(start.distance(CursorPoint(0f, 0f)) < 0.0001f)
            assertTrue(end.distance(CursorPoint(1f, 1f)) < 0.0001f)
        }
    }

    @Test fun slowTravelAndVariableRateAreContinuous() {
        val filter = OneEuroFilter(cfg)
        var t = 0L
        var p = filter.update(CursorPoint(0.4f, 0.5f), 0)
        for (i in 1..70) {
            t += if (i % 2 == 0) 24 else 52
            val next = filter.update(CursorPoint(0.4f + 0.0004f * i, 0.5f), t)
            assertTrue(next.x >= p.x)
            assertEquals(0.5f, next.y)
            p = next
        }
        assertTrue(p.x > 0.42f)
        assertEquals(p, filter.update(CursorPoint(0f, 0f), t))
    }

    @Test fun compareStationaryNoiseAndFastRampAt30Hz() {
        val old = CursorFilter(CursorConfig())
        val new = OneEuroFilter(cfg)
        var oldNoise = 0.0
        var newNoise = 0.0
        var oldLag = 0f
        var newLag = 0f
        for (i in 0..320) {
            val x = if (i < 300) 0.5f + (0.006 * sin(i * 1.7)).toFloat() else 0.5f + (i - 300) * 0.02f
            val input = CursorPoint(x, 0.5f)
            val a = old.update(input, i * 1000L / 30).x
            val b = new.update(input, i * 1000L / 30).x
            if (i < 300) {
                oldNoise += (a - 0.5) * (a - 0.5)
                newNoise += (b - 0.5) * (b - 0.5)
            } else {
                oldLag += abs(x - a)
                newLag += abs(x - b)
            }
        }
        println("Stationary RMS old/new: ${sqrt(oldNoise/300)} / ${sqrt(newNoise/300)}")
        println("Ramp mean absolute error old/new: ${oldLag/21} / ${newLag/21}")
        assertTrue(newNoise < oldNoise)
        assertTrue(newLag < oldLag)
    }
}
