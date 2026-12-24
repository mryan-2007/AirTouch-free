package dev.gestureos.camera

import org.junit.Assert.*
import org.junit.Test

class EyeScheduleTest {
    @Test fun eyeOnlyUsesEachPacedFrameUntilThermalBackoff() {
        val schedule = FaceSchedule()
        val ticks = (0L..990 step 33)
        assertEquals(31,ticks.count { schedule.due(it,true,false,false) })
        assertTrue(ticks.count { schedule.due(1000+it,true,true,false) } < 12)
    }
}
