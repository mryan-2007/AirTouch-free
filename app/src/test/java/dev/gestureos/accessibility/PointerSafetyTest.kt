package dev.gestureos.accessibility

import dev.gestureos.cursor.CursorConfig
import dev.gestureos.cursor.CursorPoint
import dev.gestureos.cursor.PointerSample
import dev.gestureos.cursor.PointerTracker
import dev.gestureos.cursor.Reason
import dev.gestureos.cursor.Source
import dev.gestureos.cursor.Tracking
import dev.gestureos.recognition.Point3
import dev.gestureos.interaction.ControlRequirements
import dev.gestureos.interaction.SystemAction
import dev.gestureos.motion.MotionConfig
import dev.gestureos.motion.MotionPose
import dev.gestureos.recognition.Gesture
import dev.gestureos.recognition.HandFixtures
import org.junit.Assert.*
import org.junit.Test

class PointerSafetyTest {
    private val cfg = CursorConfig(partialTracking = true)
    private val tracker = PointerTracker(cfg)
    private val frame = FrameAlignment(1, 0, 0)
    private val engine = SystemInteractionEngine(cfg, MotionConfig()).apply {
        enable(frame, 0, 0, ControlRequirements(true, true, true, true))
    }
    private val openHand: List<Point3> = HandFixtures.hand(Gesture.OPEN_PALM)
    private val hand: List<Point3> = HandFixtures.hand(Gesture.CLOSED_FIST).mapIndexed { i, p -> if (i in 5..8) openHand[i] else p }
    private val pinch = hand.mapIndexed { i, p -> if (i == 4) hand[8].copy(x = 0.39f) else p }

    private fun observe(ms: Long, input: PointerSample) =
        engine.observe(frame, input, CursorPoint(0.5f, 0.5f), ms, ms, false).request

    @Test fun interruptionDuringPinchRequiresAReleasedRearm() {
        for (ms in 0L..240 step 40) assertNull(observe(ms, tracker.update(hand, 480, 480, ms, ms)))
        for (ms in 280L..440 step 40) assertNull(observe(ms, tracker.update(pinch, 480, 480, ms, ms)))
        val fallback = tracker.update(emptyList(), 480, 480, 480, 480, CursorPoint(0.36f, 0.2f))
        assertEquals(Source.HOLD, fallback.source)
        assertNull(observe(480, fallback))
        for (ms in 520L..1200 step 40) assertNull(observe(ms, tracker.update(pinch, 480, 480, ms, ms)))
        for (ms in 1240L..1520 step 40) assertNull(observe(ms, tracker.update(hand, 480, 480, ms, ms)))
        val taps = (1560L..2320 step 40).mapNotNull { observe(it, tracker.update(pinch, 480, 480, it, it)) }
        assertEquals(SystemAction.TAP, taps.single().action)
    }

    @Test fun uncertainInputCannotInjectEvenWithAConflictingMotionPose() {
        val strong = tracker.update(hand, 480, 480, 0, 0)
        for (source in listOf(Source.INDEX, Source.PATCH, Source.HOLD)) {
            for (motion in MotionPose.entries) {
                val result = engine.observe(frame, strong.copy(source = source, motion = motion),
                    CursorPoint(0.9f, 0.1f), 500, 500, false)
                assertNull(result.request)
                assertFalse(result.cursor.armed)
            }
        }
    }

    @Test fun newIdentityAndStaleResultsCannotReuseThePreviousAim() {
        tracker.update(hand, 480, 480, 10, 10, handSide = "Left")
        val other = tracker.update(hand, 480, 480, 40, 40, handSide = "Right")
        assertEquals(Reason.JUMP, other.reason)
        assertFalse(other.actionable)
        assertEquals(Tracking.RECOVERING, tracker.update(hand, 480, 480, 70, 70).state)
        assertFalse(tracker.update(hand, 480, 480, 100, 500).actionable)
    }
}
