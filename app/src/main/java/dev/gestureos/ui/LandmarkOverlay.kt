package dev.gestureos.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.util.AttributeSet
import android.view.View
import android.view.MotionEvent
import dev.gestureos.cursor.CursorPoint
import dev.gestureos.cursor.regionAt
import dev.gestureos.face.Face
import kotlin.math.abs
import dev.gestureos.recognition.GestureClassifier
import dev.gestureos.cursor.CursorRect

/** Coordinates arrive in PreviewView pixels after CameraX crop, rotation, fit, and mirroring. */
class LandmarkOverlay(context: Context, attrs: AttributeSet? = null) : View(context, attrs) {
    private var points = FloatArray(0)
    var travel: CursorRect? = null
    var onEdit: ((CursorRect) -> Unit)? = null
    var imageBounds: CursorRect? = null
    private var drag: CursorPoint? = null
    private var resize = false
    private var eyes = emptyList<List<CursorPoint>>()
    fun eyes(face: Face?, map: (Float,Float) -> CursorPoint) {
        eyes = if (face == null) emptyList() else listOf(face.right,face.left).map { eye ->
            (eye.outline + listOfNotNull(eye.iris)).map { map(it.x,it.y) }
        }
        invalidate()
    }

    override fun performClick(): Boolean { super.performClick(); return true }
    override fun onTouchEvent(event: MotionEvent): Boolean {
        val bounds = imageBounds ?: return false
        val region = activeRegion ?: return false
        val edit = onEdit ?: return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val handle = 22*density
                resize = abs(event.x - region.right) < handle && abs(event.y - region.bottom) < handle
                if (!resize && !region.contains(CursorPoint(event.x,event.y))) return false
                drag = CursorPoint(event.x - region.left,event.y - region.top)
            }
            MotionEvent.ACTION_MOVE -> {
                val start = drag ?: return false
                val left = ((if (resize) region.left else event.x - start.x) - bounds.left)/bounds.width
                val top = ((if (resize) region.top else event.y - start.y) - bounds.top)/bounds.height
                val w = if (resize) ((event.x - region.left)/bounds.width).coerceIn(0.3f,1f)
                    else region.width/bounds.width
                val h = if (resize) ((event.y - region.top)/bounds.height).coerceIn(0.3f,1f)
                    else region.height/bounds.height
                edit(regionAt(left+w/2,top+h/2,w,h))
            }
            MotionEvent.ACTION_UP -> { drag = null; performClick() }
            MotionEvent.ACTION_CANCEL -> drag = null
        }
        return true
    }

    private var activeRegion: CursorRect? = null
    private val density = resources.displayMetrics.density
    private val lines = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(117, 228, 189)
        strokeWidth = 2f * density
    }
    private val joints = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }

    fun show(mappedPoints: FloatArray) {
        points = mappedPoints
        invalidate()
    }

    fun setActiveRegion(region: CursorRect?) { activeRegion = region; invalidate() }

    fun clear() { eyes = emptyList(); activeRegion = null; travel = null; imageBounds = null; show(FloatArray(0)) }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        activeRegion?.let {
            lines.style = Paint.Style.STROKE
            canvas.drawRect(it.left, it.top, it.right, it.bottom, lines)
        }
        travel?.let {
            lines.color = Color.WHITE
            canvas.drawRect(it.left,it.top,it.right,it.bottom,lines)
        }
        if (onEdit != null) activeRegion?.let { canvas.drawCircle(it.right,it.bottom,7*density,joints) }
        eyes.forEachIndexed { index, ring ->
            if (ring.size == 7) {
                lines.color = if (index == 0) Color.CYAN else Color.YELLOW
                for (i in 0..5) {
                    val a = ring[i]
                    val b = ring[(i+1)%6]
                    canvas.drawLine(a.x,a.y,b.x,b.y,lines)
                }
                canvas.drawCircle(ring[6].x,ring[6].y,2*density,joints)
            }
        }
        lines.color = Color.rgb(117,228,189)
        if (points.size != 42) return
        GestureClassifier.BONES.forEach { (a, b) ->
            canvas.drawLine(points[a * 2], points[a * 2 + 1], points[b * 2], points[b * 2 + 1], lines)
        }
        for (i in 0 until 21) canvas.drawCircle(points[i * 2], points[i * 2 + 1], 3f * density, joints)
    }
}
