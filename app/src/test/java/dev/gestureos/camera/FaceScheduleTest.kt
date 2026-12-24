package dev.gestureos.camera

import org.junit.Assert.*
import org.junit.Test

class FaceScheduleTest {
    @Test fun reduceFaceWorkWhenInactiveHotOrSlow() {
        fun count(hot: Boolean = false, active: Boolean = true, cost: Float = 20f): Int {
            val schedule = FaceSchedule()
            schedule.cost(cost)
            return (0L..2000 step 40).count { schedule.due(it,false,hot,active) }
        }
        assertTrue(count() > count(hot = true))
        assertTrue(count() > count(active = false))
        assertTrue(count() > count(cost = 76f))
    }
}
