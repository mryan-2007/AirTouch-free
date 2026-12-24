package dev.gestureos.face

import dev.gestureos.recognition.Point3
import org.junit.Assert.*
import org.junit.Test

class FaceGeometryTest {
    private val transform = FloatArray(16) { if (it % 5 == 0) 1f else 0f }
    private val shape = mapOf("eyeBlinkRight" to 0.96f,"eyeBlinkLeft" to 0.02f)
    private val points = MutableList(478) { Point3(0.5f,0.5f) }.apply {
        fun eye(ids: List<Int>, x: Float, opening: Float) {
            this[ids[0]] = Point3(x-0.06f,0.4f)
            this[ids[3]] = Point3(x+0.06f,0.4f)
            this[ids[1]] = Point3(x-0.018f,0.4f-opening)
            this[ids[2]] = Point3(x+0.018f,0.4f-opening)
            this[ids[4]] = Point3(x+0.018f,0.4f+opening)
            this[ids[5]] = Point3(x-0.018f,0.4f+opening)
            this[ids[6]] = Point3(x,0.4f)
        }
        eye(listOf(33,160,158,133,153,144,468),0.35f,0.004f)
        eye(listOf(362,385,387,263,373,380,473),0.65f,0.024f)
    }
    @Test fun unmirroredInputUsesAnatomicalRightThenMirrorsPreviewOnly() {
        val f = FaceGeometry.measure(points,shape,transform,640,480)!!
        assertTrue(f.safe)
        assertTrue(f.right.blink > f.left.blink)
        assertTrue(f.right.ear < f.left.ear)
        assertEquals(0.30f,f.left.ear,0.001f)
        assertEquals(0.65f,1f - f.right.iris!!.x,0.001f)
        assertEquals(0f,f.yaw,0.01f)
    }
    @Test fun mirroredInputCannotSilentlySwitchSides() {
        assertNull(FaceGeometry.measure(points.map { it.copy(x = 1f-it.x) },shape,transform,640,480))
        assertNull(FaceGeometry.measure(points.take(468),shape,transform,640,480))
        assertNull(FaceGeometry.measure(points,emptyMap(),transform,640,480))
    }
}
