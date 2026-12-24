package dev.gestureos.gaze

import dev.gestureos.cursor.CursorPoint
import dev.gestureos.face.*
import org.junit.Assert.*
import org.junit.Test

internal val center = CursorPoint(.5f,.5f)
internal fun face(p: CursorPoint = center): Face {
    val x = p.x-.5f
    val y = p.y-.5f
    val eye = Eye(.3f,.04f,-.09f*x+.018f*y,.02f*x+.056f*y)
    return Face(eye,eye.copy(horizontal=eye.horizontal+.018f))
}
internal fun feature(p: CursorPoint) = GazeFeatures.measure(face(p),null)!!
internal fun grid() = GazeCalibration(false,false,null).targets.dropLast(1).map { Observation(it,feature(it)) }
internal fun model() = GazeFit.fit(grid(),feature(center),.48f)!!

class GazeFitTest {
    @Test fun bothAxesAndMirroringAreLearnedByTarget() {
        val model = model()
        assertTrue(model.error < .015f)
        for (p in listOf(CursorPoint(.32f,.76f),CursorPoint(.82f,.5f),CursorPoint(.5f,.1f))) {
            assertTrue(model.predict(feature(p))!!.distance(p) < .01f)
        }
        assertEquals(model,GazeModel.decode(model.encode()))
        assertNull(GazeModel.decode("NaN"))
        assertNull(model.predict(feature(center).copy(yaw=20f)))
        assertNull(model.predict(feature(center).copy(disparityY=.1f)))
    }
    @Test fun rejectConstantCorrelatedDriftingAndRepeatedTargets() {
        val neutral = feature(center)
        assertNull(GazeFit.fit(grid().map { it.copy(features=neutral) },neutral,1f))
        assertNull(GazeFit.fit(grid().map { it.copy(features=it.features.copy(x=it.features.y)) },neutral,1f))
        assertNull(GazeFit.fit(grid(),feature(CursorPoint(.2f,.8f)),.5f))
        assertNull(GazeFit.fit(grid()+grid(),neutral,.5f))
        assertNull(model().recenter(feature(CursorPoint(.9f,.9f)),1f))
        val bias = feature(CursorPoint(.56f,.47f))
        assertTrue(model().recenter(bias,1f)!!.predict(bias)!!.distance(center)<.0001f)
    }
    @Test fun stableTargetsRejectBlinksAndReduceIsolatedOutliers() {
        val exercise = GazeCalibration(false,false,null)
        assertEquals(10,exercise.targets.size)
        var t = 0L
        fun add(f: Face) {
            t += 100
            exercise.add(FaceSample(t,f,1),t+70)
        }
        repeat(10) { add(face()) }
        add(face().copy(right=Eye(.02f,.98f)))
        assertEquals(0,exercise.samples)
        exercise.retry()
        exercise.targets.forEachIndexed { i,p ->
            repeat(17) { add(face(if (it == 12) CursorPoint(.95f,.95f) else p)) }
            assertEquals(i+1,exercise.index)
        }
        assertEquals(model(),exercise.result(.48f,null,1f))
        assertNull(GazeFeatures.measure(face().copy(left=Eye(.3f,0f,irisValid=false)),null))
    }
}
