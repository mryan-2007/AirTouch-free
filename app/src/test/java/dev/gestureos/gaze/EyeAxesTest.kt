package dev.gestureos.gaze

import dev.gestureos.face.FaceGeometry
import dev.gestureos.recognition.Point3
import kotlin.math.*
import org.junit.Assert.*
import org.junit.Test

class EyeAxesTest {
    private fun mesh(roll: Float, dx: Float, dy: Float, width: Int, height: Int): GazeFeatures? {
        val landmarks = MutableList(478) { Point3(.5f,.5f) }
        // Known geometry in camera pixels with opposite anatomical sides sharing image axes.
        fun point(x: Float,y: Float) = Point3(.5f+(x*cos(roll)-y*sin(roll))/width,
            .5f+(x*sin(roll)+y*cos(roll))/height)
        fun eye(center: Float, ids: IntArray, iris: Int) {
            val xs = listOf(-24,-10,10,24,10,-10)
            val ys = listOf(0,-7,-7,0,7,7)
            ids.forEachIndexed { i,index -> landmarks[index] = point(center+xs[i],ys[i].toFloat()) }
            val x = center+48*dx
            val y = 48*dy
            landmarks[iris] = point(x,y)
            landmarks[iris+1] = point(x+8,y)
            landmarks[iris+2] = point(x,y-8)
            landmarks[iris+3] = point(x-8,y)
            landmarks[iris+4] = point(x,y+8)
        }
        eye(-52f,intArrayOf(33,160,158,133,153,144),468)
        eye(52f,intArrayOf(362,385,387,263,373,380),473)
        val mat = FloatArray(16) { if (it%5 == 0) 1f else 0f }
        mat[0] = cos(roll)
        mat[1] = sin(roll)
        val f = FaceGeometry.measure(landmarks,mapOf("eyeBlinkRight" to .03f,"eyeBlinkLeft" to .04f),
            mat,width,height) ?: return null
        return GazeFeatures.measure(f,null)
    }

    @Test fun anatomicalIrisRingsAndRolledEyeAxesAreInvariantToBufferAspect() {
        for (roll in listOf(-.32f,0f,.35f)) for (width in listOf(480,640)) {
            val h = 1120-width
            val horizontal = mesh(roll,.045f,0f,width,h)!!
            val vertical = mesh(roll,0f,-.036f,width,h)!!
            assertEquals(.045f,horizontal.x,.0001f)
            assertEquals(0f,horizontal.y,.0001f)
            assertEquals(-.036f,vertical.y,.0001f)
            assertEquals(0f,vertical.x,.0001f)
            assertEquals(0f,vertical.disparityX,.0001f)
            assertEquals(0f,horizontal.disparityY,.0001f)
        }
    }
}
