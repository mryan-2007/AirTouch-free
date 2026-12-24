package dev.gestureos.face

import dev.gestureos.cursor.*
import dev.gestureos.interaction.SystemAction
import org.junit.Assert.*
import org.junit.Test

class WinkTest {
    private val open = Eye(0.31f, 0.04f)
    private val closed = Eye(0.07f, 0.88f)
    private val neutral = Face(open,open)
    private val right = Face(closed,open)
    private val left = Face(open,closed)
    private val both = Face(closed,closed)
    private val range = LidRange(0.31f,0.07f,0.04f,0.88f)
    private val profile = EyeProfile(range,range,200,0.1f)
    private val corner = CursorPoint(1f,0f)
    private fun engine(s: Shortcuts = Shortcuts()) = WinkEngine(profile,s).apply {
        for (t in 0L..200 step 50) frame(t,neutral)
    }
    private fun WinkEngine.frame(t: Long, f: Face?, aim: CursorPoint = corner, now: Long = t) =
        update(FaceSample(t,f,if (f == null) 0 else 1),aim,now)
    private fun WinkEngine.close(t: Long, f: Face, duration: Long): WinkResult {
        for (ms in t until t+duration step 50) assertNull(frame(ms,f).action)
        return frame(t+duration,neutral,CursorPoint(0.9f,0.1f))
    }

    @Test fun rightLocksAtOnsetAndSingleHasNoDoubleDelay() {
        val e = engine()
        val r = e.close(250,right,250)
        assertEquals(corner,r.locked)
        assertEquals(SystemAction.TAP,r.action)
        assertNull(e.close(550,right,250).action)
    }
    @Test fun leftAndLongClosuresAreOptInAndExclusive() {
        assertNull(engine().close(250,left,250).action)
        assertNull(engine().close(250,right,900).action)
        val s = Shortcuts(back = true,home = true,longPress = true)
        assertEquals(SystemAction.BACK,engine(s).close(250,left,250).action)
        assertEquals(SystemAction.HOME,engine(s).close(250,left,900).action)
        assertEquals(SystemAction.LONG_PRESS,engine(s).close(250,right,900).action)
    }
    @Test fun rejectNaturalAndAsynchronousBlinks() {
        assertNull(engine().close(250,both,250).action)
        assertNull(engine().close(250,right,100).action)
        val e = engine()
        e.frame(250,right)
        e.frame(300,right)
        e.frame(350,both)
        assertNull(e.close(400,left,250).action)
    }
    @Test fun headMovementSquintCropStaleAndMultipleFacesCancel() {
        for (bad in listOf(null,right.copy(yaw = 18f),right.copy(down = 0.8f),right.copy(left = Eye(0.16f,0.42f)))) {
            val e = engine()
            for (ms in 250L..450 step 50) e.frame(ms,right)
            assertNull(e.frame(500,bad).action)
            assertNull(e.frame(550,neutral).action)
        }
        for (sample in listOf(FaceSample(500,neutral,2), FaceSample(220,neutral,1),FaceSample(750,neutral,1))) {
            val e = engine()
            for (ms in 250L..450 step 50) e.frame(ms,right)
            assertNull(e.update(sample,corner,750).action)
        }
    }
    @Test fun optionalDoubleWaitsAndCommitsExactlyOnce() {
        val opts = Shortcuts(doubleTap = true)
        val e = engine(opts)
        assertNull(e.close(250,right,250).action)
        e.frame(550,neutral)
        assertEquals(SystemAction.DOUBLE_TAP,e.close(650,right,250).action)
        val single = engine(opts)
        assertNull(single.close(250,right,250).action)
        for (t in 550L..1000 step 50) assertNull(single.frame(t,neutral).action)
        assertEquals(SystemAction.TAP,single.frame(1050,neutral).action)
        assertNull(single.frame(1100,neutral).action)
    }
    @Test fun bilateralPauseAndRaisedBrowResumeDoNotClick() {
        val e = engine(Shortcuts(pause = true,resume = true))
        for (t in 250L..2300 step 50) assertNull(e.frame(t,both).action)
        assertTrue(e.paused)
        for (t in 2350L..3000 step 50) assertNull(e.frame(t,neutral.copy(brow = 0.85f)).action)
        assertFalse(e.paused)
    }
    @Test fun profileNeedsIndependentEventsAndConfirmation() {
        val calibration = EyeCalibration()
        var ms = 0L
        fun add(face: Face) { ms+=50; calibration.add(FaceSample(ms,face,1)) }
        fun close(face: Face,n: Int) { add(neutral); repeat(n){ add(face) }; add(neutral) }
        repeat(24) { add(neutral) }
        repeat(3) { close(both,2) }
        repeat(5) { close(right,5) }
        repeat(5) { close(left,5) }
        close(right,17)
        close(left,17)
        repeat(24) { add(Face(open.copy(horizontal = if (it < 10) -0.13f else 0.13f),open)) }
        assertEquals(EyeStep.CONFIRM_RIGHT,calibration.step)
        assertNull(calibration.profile())
        close(left,5)
        assertNull(calibration.profile())
        close(right,5)
        val stored = calibration.profile()!!
        assertEquals(stored,EyeProfile.decode(stored.encode()))
        assertNull(EyeProfile.decode("broken"))
    }
    @Test fun simultaneousInputsAreBlockedAcrossModeChanges() {
        val input = PointerSample(Tracking.TRACKING,corner,Source.HAND,Reason.OK,CursorPose(true,true,true,0.8f))
        for (mode in listOf(InputMode.HAND_WINK, InputMode.COMBINED)) {
            val c = HybridControl(CursorConfig(),VisionPlan(mode,profile))
            for (t in 0L..400 step 50) c.update(input,FaceSample(t,neutral,1),t,t)
            val pinch = input.copy(pose = input.pose.copy(pinchRatio = 0.18f))
            for (t in 450L..800 step 50) {
                val choice = c.update(pinch,FaceSample(t,right,1),t,t)
                assertFalse(choice.allowed)
                assertNull(choice.action)
            }
            c.interrupt()
            assertNull(c.update(input,FaceSample(850,neutral,1),850,850).action)
        }
        assertFalse(HybridControl(CursorConfig(),VisionPlan(InputMode.EYE_PREVIEW)).update(input,null,0,0).allowed)
    }
}
