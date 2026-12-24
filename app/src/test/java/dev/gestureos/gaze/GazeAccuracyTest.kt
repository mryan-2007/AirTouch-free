package dev.gestureos.gaze

import dev.gestureos.cursor.*
import dev.gestureos.face.Decision
import dev.gestureos.interaction.SystemAction
import kotlin.random.Random
import org.junit.Assert.*
import org.junit.Test

class GazeAccuracyTest {
    @Test fun unseenTrialsCountHitsMissesAndRepeatedSelections() {
        val test = GazeAccuracy(1000f,1800f,Random(7))
        assertEquals(9,test.targets.size)
        assertTrue(test.targets.none { it.point in GazeCalibration(true,false,null).targets })
        var t = 0L
        test.targets.forEachIndexed { i,target ->
            val p = if (i==0) center else target.point
            repeat(37) { k ->
                val decision = if (k in 18..19) Decision(action=SystemAction.TAP) else Decision()
                test.add(GazeOutput(CursorResult(CursorState.POINTING,p),decision,GazeStatus.STEADY),t)
                t += 100
            }
        }
        assertTrue(test.done)
        assertEquals(8,test.trials.count { it.hit })
        assertEquals(10,test.falseSelections)
        assertEquals(0f,test.median,0f)
        assertEquals(0f,test.jitter,0f)
        assertTrue(test.p95 > 50)
    }
}
