package dev.gestureos.face

import dev.gestureos.accessibility.*
import dev.gestureos.cursor.*
import dev.gestureos.motion.MotionConfig
import dev.gestureos.interaction.ControlRequirements
import dev.gestureos.interaction.SystemAction
import org.junit.Assert.*
import org.junit.Test

class HybridDispatchTest {
    private val cfg = CursorConfig()
    private val r = LidRange(0.30f,0.05f,0.06f,0.90f)
    private val profile = EyeProfile(r,r,200,0.2f)
    private val open = Eye(0.3f,0.04f)
    private val neutral = Face(open,open)
    private val wink = Face(Eye(0.06f,0.94f),open)
    private val edge = CursorPoint(0f,1f)
    private val input = PointerSample(Tracking.TRACKING,edge,Source.HAND,Reason.OK,CursorPose(true,true,true,0.75f))
    private val alignment = FrameAlignment(1,1,0)

    private fun sequence(mode: InputMode, pinch: Boolean = false, lost: Boolean = false,
                         skipped: Boolean = false, close: Boolean = true): List<SystemActionRequest> {
        val gate = HybridControl(cfg,VisionPlan(mode,profile))
        val engine = SystemInteractionEngine(cfg,MotionConfig())
        engine.enable(alignment,0,0,ControlRequirements(true,true,true,true))
        return (0L..1200 step 40).mapNotNull { t ->
            val aiming = if (lost && t == 640L) input.copy(source = Source.PATCH)
                else if (t in 480..800 && pinch) input.copy(pose = input.pose.copy(pinchRatio = 0.15f))
                else if (t >= 480) input.copy(point = CursorPoint(0.024f,0.96f)) else input
            val face = if (close && t in 480..760) wink else neutral
            val sample = if (skipped && t%80 != 0L) null else FaceSample(t,face,1)
            val decision = gate.update(aiming,sample,t,t)
            val result = engine.observe(alignment,aiming,null,t,t,false,decision)
            result.request?.also { engine.complete(it.id,ActionOutcome.COMPLETED) }
        }
    }
    @Test fun stableAimLocksBeforeWinkAndDispatchesOneHotspot() {
        for (mode in listOf(InputMode.HAND_WINK,InputMode.COMBINED)) {
            val hit = sequence(mode,skipped = true).single()
            assertEquals(SystemAction.TAP,hit.action)
            assertEquals(edge,hit.position)
        }
    }
    @Test fun interruptedOrConflictingGesturesCannotDispatch() {
        assertTrue(sequence(InputMode.COMBINED,lost = true).isEmpty())
        assertTrue(sequence(InputMode.COMBINED,pinch = true).isEmpty())
        assertTrue(sequence(InputMode.HAND_WINK,pinch = true,close = false).isEmpty())
        assertTrue(sequence(InputMode.EYE_PREVIEW).isEmpty())
        assertTrue(sequence(InputMode.HAND).isEmpty())
    }
    @Test fun aLargeDepartureOrSupersededObservationCancelsTheTarget() {
        for (move in listOf(false,true)) {
            val gate = HybridControl(cfg,VisionPlan(InputMode.HAND_WINK,profile))
            for (t in 0L..400 step 50) gate.update(input,FaceSample(t,neutral,1),t,t)
            for (t in 450L..650 step 50) assertEquals(edge,gate.update(input,FaceSample(t,wink,1),t,t).lock)
            val point = if (move) input.copy(point = CursorPoint(0.8f,0.8f)) else input
            val sample = if (move) FaceSample(700,neutral,1) else FaceSample(700,null,-1)
            val invalid = gate.update(point,sample,700,700)
            assertFalse(invalid.allowed)
            assertNull(invalid.action)
            assertNull(gate.update(input,FaceSample(750,neutral,1),750,750).action)
        }
    }

    @Test fun handAndCombinedStillDispatchPinchesWithEyesOpen() {
        for (mode in listOf(InputMode.HAND,InputMode.COMBINED))
            assertEquals(SystemAction.TAP,sequence(mode,pinch = true,close = false).single().action)
    }
}
