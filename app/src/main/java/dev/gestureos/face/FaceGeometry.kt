package dev.gestureos.face

import dev.gestureos.recognition.Point3
import kotlin.math.*

enum class InputMode { HAND, HAND_WINK, COMBINED, EYE_PREVIEW, EYE_CONTROL;
    val usesHand get() = this != EYE_PREVIEW && this != EYE_CONTROL
    val usesFace get() = this != HAND
    val usesWink get() = usesHand && usesFace
    val usesPinch get() = this == HAND || this == COMBINED
}

data class Eye(val ear: Float, val blink: Float, val horizontal: Float = 0f, val vertical: Float = 0f,
               val outline: List<Point3> = emptyList(), val iris: Point3? = null, val irisValid: Boolean = true)
data class Face(val right: Eye, val left: Eye, val yaw: Float = 0f, val pitch: Float = 0f,
                val roll: Float = 0f, val brow: Float = 0f, val down: Float = 0f,
                val center: Point3 = Point3(0.5f, 0.5f), val width: Float = 0.3f,
                val interocular: Float = width * .68f) {
    val safe get() = abs(yaw) < 28 && abs(pitch) < 24 && abs(roll) < 28 && down < 0.65f &&
        listOf(right, left).all { it.ear in 0f..0.65f && it.blink in 0f..1f }
    fun continuous(previous: Face) = abs(yaw - previous.yaw) < 11 && abs(pitch - previous.pitch) < 10 &&
        abs(roll - previous.roll) < 12 && width / previous.width in 0.77f..1.3f &&
        center.distance(previous.center) < width * 0.34f
}

data class FaceSample(val at: Long, val face: Face?, val count: Int, val costMs: Float = 0f)

/** Anatomical sides in an upright, unmirrored image. Mirroring is a display operation. */
object FaceGeometry {
    private val right = intArrayOf(33, 160, 158, 133, 153, 144)
    private val left = intArrayOf(362, 385, 387, 263, 373, 380)

    fun measure(p: List<Point3>, scores: Map<String, Float>, matrix: FloatArray, w: Int, h: Int): Face? {
        if (p.size < 478 || matrix.size != 16 || matrix.any { !it.isFinite() } || w <= 0 || h <= 0) return null
        fun length(a: Point3, b: Point3) = hypot((a.x-b.x)*w, (a.y-b.y)*h)
        fun visible(a: Point3) = a.isFinite() && a.x in 0f..1f && a.y in 0f..1f
        fun eye(ids: IntArray, irisId: Int, name: String): Eye? {
            val ring = ids.map { p[it] }
            val iris = p[irisId]
            if (!visible(iris) || !ring.all(::visible)) return null
            val span = length(ring[0], ring[3])
            if (span < 10f) return null
            val ear = (length(ring[1], ring[5]) + length(ring[2], ring[4])) / (2 * span)
            val dx = (ring[3].x - ring[0].x) * w / span
            val dy = (ring[3].y - ring[0].y) * h / span
            val x = (iris.x - (ring[3].x + ring[0].x) / 2) * w / span
            val y = (iris.y - (ring[3].y + ring[0].y) / 2) * h / span
            if (hypot(x,y) > 0.52f) return null
            // A closed lid can invalidate an iris while still providing useful wink evidence.
            val rim = (1..4).map { p[irisId+it] }
            val valid = rim.all { visible(it) && length(iris,it)/span in .045f.. .35f } &&
                (0..1).all { i ->
                    val a = rim[i]
                    val b = rim[i+2]
                    length(iris,Point3((a.x+b.x)/2,(a.y+b.y)/2)) < .065f*span
                }
            return Eye(ear, scores[name] ?: return null, x*dx + y*dy, y*dx - x*dy, ring, iris, valid)
        }
        val r = eye(right, 468, "eyeBlinkRight") ?: return null
        val l = eye(left, 473, "eyeBlinkLeft") ?: return null
        if (r.iris!!.x >= l.iris!!.x || !visible(p[1])) return null
        val span = length(p[33],p[133]) / length(p[362],p[263])
        if (span !in 0.60f..1.67f) return null
        // FaceLandmarkerResult returns a column-major canonical-to-camera transform.
        fun deg(y: Float, x: Float) = Math.toDegrees(atan2(y,x).toDouble()).toFloat()
        val yaw = deg(-matrix[2], hypot(matrix[0], matrix[1]))
        val pitch = deg(matrix[6], matrix[10])
        val roll = deg(matrix[1], matrix[0])
        fun midpoint(a: Int,b: Int) = Point3((p[a].x+p[b].x)/2,(p[a].y+p[b].y)/2)
        return Face(r,l,yaw,pitch,roll,scores["browInnerUp"] ?: 0f,
            minOf(scores["eyeLookDownLeft"] ?: 0f, scores["eyeLookDownRight"] ?: 0f), p[1],
            length(p[33], p[263]) / w, length(midpoint(33,133),midpoint(362,263)) / w)
    }
}
