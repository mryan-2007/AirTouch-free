package dev.gestureos.camera

import dev.gestureos.cursor.CursorPoint
import dev.gestureos.cursor.CursorTransform
import org.junit.Assert.assertEquals
import org.junit.Test

class PreviewSpaceTest {
    @Test fun uprightEyesAndCropCornersSurvivePreviewRotationFitFillAndMirror() {
        // Model the CameraX normalized sensor viewport -> view matrix independently.
        for (degrees in listOf(0,90,180,270)) for (mirror in listOf(true,false))
            for (fit in listOf(true,false)) for (vw in listOf(320f,1024f)) {
                val vh = 600f
                val w = if (degrees % 180 == 0) 640 else 480
                val h = if (w == 640) 480 else 640
                val scale = if (fit) minOf(vw/w,vh/h) else maxOf(vw/w,vh/h)
                val sx = w * scale * (if (mirror) -1 else 1)
                val sy = h * scale
                val x = (vw-sx)/2
                val y = (vh-sy)/2
                val camera = when (degrees) {
                    0 -> CursorTransform(sx/w,0f,x,0f,sy/h,y)
                    90 -> CursorTransform(0f,-sx/h,x+sx,sy/w,0f,y)
                    180 -> CursorTransform(-sx/w,0f,x+sx,0f,-sy/h,y+sy)
                    else -> CursorTransform(0f,sx/h,x,-sy/w,0f,y+sy)
                }
                val projection = camera.fromUprightCrop(w,h,degrees)
                for (p in listOf(CursorPoint(.35f,.41f),CursorPoint(.65f,.41f),
                    CursorPoint(0f,0f),CursorPoint(1f,1f),CursorPoint(.5f,.5f))) {
                    val actual = projection.map(CursorPoint(p.x*w,p.y*h))
                    assertEquals(x + p.x*sx, actual.x, .001f)
                    assertEquals(y + p.y*sy, actual.y, .001f)
                }
                val box = projection.visibleBounds(w.toFloat(),h.toFloat(),vw,vh)!!
                assertEquals(minOf(vw,w*scale),box.width,.001f)
                assertEquals(minOf(vh,h*scale),box.height,.001f)
            }
    }
}
