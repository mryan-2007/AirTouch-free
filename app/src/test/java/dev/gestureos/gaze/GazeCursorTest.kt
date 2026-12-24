package dev.gestureos.gaze

import dev.gestureos.accessibility.*
import dev.gestureos.cursor.*
import dev.gestureos.face.*
import dev.gestureos.interaction.*
import dev.gestureos.motion.MotionConfig
import org.junit.Assert.*
import org.junit.Test

class GazeCursorTest {
    private val range = LidRange(.3f,.05f,.04f,.93f)
    private val plan = VisionPlan(InputMode.EYE_CONTROL,EyeProfile(range,range,200,.1f))
    private val alignment = FrameAlignment(1,1,0)
    private val closed = Eye(.05f,.92f)
    private val right = face().copy(right=closed)
    private fun provider(mode: InputMode = InputMode.EYE_CONTROL) =
        GazeCursorProvider(model(),EyeMethod.DIRECT,GazeSettings(),plan.copy(mode=mode))

    @Test fun eyeOnlyTracksAndDispatchesOnceAtPreWinkAim() {
        assertFalse(plan.mode.usesHand)
        assertTrue(plan.mode.usesFace)
        val engine = SystemInteractionEngine(CursorConfig(),MotionConfig())
        assertTrue(engine.enable(alignment,0,0,ControlRequirements(true,true,true,true)))
        val gaze = provider()
        val requests = mutableListOf<SystemActionRequest>()
        var previous: CursorPoint? = null
        for (t in 0L..1500 step 80) {
            val f = if (t in 640..880) right else face(CursorPoint(.1f,.9f))
            val out = gaze.update(FaceSample(t,f,1),t+80)
            assertNotNull(out.cursor.position)
            if (t == 560L) previous = out.cursor.position
            if (t in 640..960) assertEquals(previous,out.cursor.position)
            val action = engine.observeGaze(alignment,out,t,t+80,false).request
            if (action != null) {
                requests.add(action)
                assertNull(engine.observeGaze(alignment,out,t,t+80,false).request)
            }
        }
        assertEquals(SystemAction.TAP,requests.single().action)
        assertEquals(previous,requests.single().position)
    }

    @Test fun naturalBlinkLossAmbiguityPreviewAndAbruptMovementCannotClick() {
        for (scenario in 0..6) {
            val gaze = provider(if (scenario==4) InputMode.EYE_PREVIEW else InputMode.EYE_CONTROL)
            for (t in 0L..1300 step 80) {
                val f = when {
                    t==560L && scenario==5 -> face(CursorPoint(.9f,.1f))
                    t !in 640..880 -> face()
                    scenario==0 || scenario==6 && t>=720 -> right.copy(left=closed)
                    scenario==1 && t==800L -> null
                    else -> right
                }
                val sample = FaceSample(t,f,if (scenario==2 && t==720L) 2 else 1)
                assertNull(gaze.update(sample,t+if (scenario==3 && t==800L) 220 else 50).decision.action)
            }
        }
    }

    @Test fun interruptionAndReacquisitionAreBounded() {
        val gaze = provider()
        val a = gaze.update(FaceSample(100,face(),1),150).cursor.position!!
        assertNull(gaze.update(null,170).cursor.position)
        val b = gaze.update(FaceSample(400,face(CursorPoint(.1f,.1f)),1),460)
        assertTrue(a.distance(b.cursor.position!!) < .06f)
        assertFalse(b.cursor.armed)
        assertEquals(GazeStatus.RECENTER,gaze.update(FaceSample(500,face().copy(yaw=18f),1),560).status)
    }

    @Test fun relativeStopsAtNeutralAndNeverIntegratesTimeWhileFrozen() {
        val mouse = EyeMotion(EyeMethod.RELATIVE,GazeSettings())
        for (t in 0L..800 step 80) mouse.move(CursorPoint(.79f,.5f),t)
        val p = mouse.position!!
        assertTrue(p.x>.7f)
        assertEquals(.5f,p.y,0f)
        repeat(4) { mouse.move(center,880L+80*it) }
        assertEquals(p,mouse.position)
        mouse.freeze()
        assertEquals(p,mouse.move(CursorPoint(.1f,.3f),5000))
    }
    @Test fun directEdgesSettingsRoundTripAndSpikeRejection() {
        val s = GazeSettings()
        assertEquals(s,GazeSettings.decode(s.encode()))
        val m = EyeMotion(EyeMethod.DIRECT,s)
        m.move(center,0)
        assertNull(m.move(CursorPoint(.99f,.99f),80))
        assertEquals(center,m.move(center,160))
        for (t in 240L..1200 step 80) m.move(CursorPoint(.09f,.91f),t)
        assertEquals(CursorPoint(0f,1f),m.position)
    }
}
